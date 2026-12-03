package app.frost.browser.ai

/**
 * Where page summaries come from. Everything except Claude speaks the
 * OpenAI-compatible `/chat/completions` API, so any such service works.
 * Model names are only defaults – they can be changed in settings.
 */
enum class AiProvider(
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val keyHint: String,
    val free: Boolean,
) {
    Claude("Claude", "", "claude-opus-5-5", "console.anthropic.com", free = false),
    Groq("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "console.groq.com/keys", free = true),
    OpenRouter("OpenRouter", "https://openrouter.ai/api/v1", "meta-llama/llama-3.3-70b-instruct:free", "openrouter.ai/keys", free = true),
    Gemini("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash", "aistudio.google.com/apikey", free = true),
    Custom("Własny", "", "", "dowolne API zgodne z OpenAI (np. Ollama, LM Studio)", free = true),
}
