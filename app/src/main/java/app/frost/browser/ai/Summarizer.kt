package app.frost.browser.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import app.frost.browser.util.tr

/**
 * "Pinch to summarize": grabs the readable text of the page and streams a
 * short summary from Claude.
 *
 * The text comes from the open page itself (see PageHelper), so pages behind
 * a login work too; only when that fails is the address fetched again.
 */
object Summarizer {

    private const val MODEL = "claude-opus-5-5"
    private const val MAX_CHARS = 150_000

    private var client: AnthropicClient? = null
    private var clientKey: String? = null

    private fun client(apiKey: String): AnthropicClient {
        if (client == null || clientKey != apiKey) {
            client = AnthropicOkHttpClient.builder().apiKey(apiKey).build()
            clientKey = apiKey
        }
        return client!!
    }

    class Page(val title: String, val text: String, val truncated: Boolean)

    /** The page as the user sees it, read from the open tab. */
    fun pageOf(a: app.frost.browser.engine.Article): Page? =
        a.text.takeIf { it.length > 200 }?.let { Page(a.title, it.take(MAX_CHARS), it.length > MAX_CHARS) }

    /** Fallback for pages the helper can't read: fetches the address again, signed out. */
    suspend fun readPage(url: String): Page = withContext(Dispatchers.IO) {
        val doc = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Android 15; Mobile; rv:140.0) Gecko/140.0 Firefox/140.0")
            .timeout(15_000)
            .followRedirects(true)
            .get()
        doc.select("script, style, noscript, nav, footer, header, aside, form, svg, iframe").remove()
        val root = doc.selectFirst("article") ?: doc.selectFirst("main") ?: doc.body()
        val text = root.text()
        Page(doc.title(), text.take(MAX_CHARS), text.length > MAX_CHARS)
    }

    /**
     * Streams the summary; [onText] receives the text accumulated so far.
     * Throws on network/API errors so the UI can show them.
     */
    suspend fun summarize(apiKey: String, url: String, page: Page, onText: (String) -> Unit) =
        withContext(Dispatchers.IO) {
            val params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16000L)   // thinking is always on for this model and counts towards the cap
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
                // Server-side fallback if the model declines a request.
                .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                .system(systemPrompt())
                .addUserMessage(userMessage(url, page, MAX_CHARS))
                .build()

            val sb = StringBuilder()
            var refused = false
            client(apiKey).messages().createStreaming(params).use { stream ->
                val it = stream.stream().iterator()
                while (it.hasNext()) {
                    currentCoroutineContext().ensureActive()
                    val event = it.next()
                    event.contentBlockDelta().ifPresent { d ->
                        d.delta().text().ifPresent { t ->
                            sb.append(t.text())
                            val now = sb.toString()
                            // the UI state lives on the main thread
                            kotlinx.coroutines.runBlocking(Dispatchers.Main) { onText(now) }
                        }
                    }
                    event.messageDelta().ifPresent { md ->
                        md.delta().stopReason().ifPresent { r ->
                            if (r.toString().contains("refusal", ignoreCase = true)) refused = true
                        }
                    }
                }
            }
            if (refused && sb.isBlank()) withContext(Dispatchers.Main) { onText(tr("Nie udało się streścić tej strony.")) }
        }

    /** English name of the language summaries are written in (from settings). */
    @Volatile var replyLanguage: String? = null

    private fun systemPrompt(): String {
        val language = replyLanguage ?: Locale.getDefault().getDisplayLanguage(Locale.ENGLISH)
        return "You summarize web pages for a mobile browser. Reply in $language. " +
            "Start with one bold sentence that captures the page, then 3 to 6 short bullet points " +
            "with the most useful facts, numbers and conclusions. Plain Markdown only (bold and '- ' bullets), " +
            "no headings, no preamble. If the text looks like a login wall, cookie notice or an empty page, say so in one sentence."
    }

    private fun userMessage(url: String, page: Page, limit: Int) = buildString {
        val truncated = page.truncated || page.text.length > limit
        append("URL: ").append(url).append('\n')
        append("Title: ").append(page.title).append('\n')
        if (truncated) append("(The page was very long; only its first part is included.)\n")
        append("\n<page>\n").append(page.text.take(limit)).append("\n</page>")
    }

    /** Free tiers have small per-minute token limits, so send less text there. */
    private const val FREE_MAX_CHARS = 24_000

    /**
     * Any OpenAI-compatible `/chat/completions` endpoint (Groq, OpenRouter,
     * Gemini, Ollama, LM Studio…), streamed over server-sent events.
     */
    suspend fun summarizeCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        url: String,
        page: Page,
        onText: (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("max_tokens", 1200)
            .put("temperature", 0.3)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt()))
                    .put(JSONObject().put("role", "user").put("content", userMessage(url, page, FREE_MAX_CHARS))),
            )
        val conn = (URL(baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
            if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("X-Title", "Frost")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val msg = runCatching { JSONObject(err).getJSONObject("error").optString("message") }.getOrNull()
                throw IllegalStateException("HTTP $code" + (msg?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""))
            }
            val sb = StringBuilder()
            conn.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    currentCoroutineContext().ensureActive()
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val delta = runCatching {
                        JSONObject(data).getJSONArray("choices").getJSONObject(0)
                            .optJSONObject("delta")?.optString("content").orEmpty()
                    }.getOrDefault("")
                    if (delta.isNotEmpty()) {
                        sb.append(delta)
                        withContext(Dispatchers.Main) { onText(sb.toString()) }
                    }
                }
            }
            if (sb.isBlank()) withContext(Dispatchers.Main) { onText(tr("Model nie zwrócił odpowiedzi.")) }
        } finally {
            conn.disconnect()
        }
    }
}
