package app.zawias.guard

import android.content.Context
import android.content.Intent
import android.net.Uri

/** TikTok i wszystkie jego mody w telefonie: otwierają linki TikToka i mają w środku jego okna, choć nazwa pakietu bywa inna. */
fun findTikToks(c: Context): Set<String> = TIKTOK + listOf("snssdk1233", "snssdk1180").flatMap { scheme ->
    runCatching { c.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://user")), 0) }.getOrDefault(emptyList())
        .filter { it.activityInfo.name.startsWith("com.ss.android.ugc.aweme.") }.map { it.activityInfo.packageName }
}
