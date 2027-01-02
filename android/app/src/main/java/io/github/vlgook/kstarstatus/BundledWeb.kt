package io.github.vlgook.kstarstatus

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * Код сторінки статусів (dash.html, disclaimer.js, android.js) і Chart.js вшиті в APK, у assets/kstar-status/.
 * Усі запити WebView до vlgook.github.io/kstar-status/ застосунок віддає з APK і в мережу не пускає:
 * код, який бачить токен користувача на сторінці порталу, міняється лише з новою версією APK,
 * підписаною ключем релізу, а не з кожною зміною на GitHub Pages.
 */
object BundledWeb {
    private const val HOST = "vlgook.github.io"
    private const val DIR = "/kstar-status/"
    private val FILES = mapOf(
        "dash.html" to "text/html",
        "disclaimer.js" to "text/javascript",
        "chart.umd.js" to "text/javascript",
        "android/web/android.js" to "text/javascript",
    )
    // сторінка порталу бере dash.html через fetch з іншого домену, тож потрібен дозвіл CORS
    private val HEADERS = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")

    /** Відповідь з APK для адреси GitHub Pages застосунку або null, якщо адреса не наша. */
    fun intercept(ctx: Context, url: Uri?): WebResourceResponse? {
        if (url == null || !HOST.equals(url.host, ignoreCase = true) ||
            (!url.scheme.equals("https", ignoreCase = true) && !url.scheme.equals("http", ignoreCase = true))) return null
        val path = url.path ?: return null
        if (!path.startsWith(DIR)) return null
        val rel = path.removePrefix(DIR)
        val type = FILES[rel] ?: return notFound()
        return try {
            WebResourceResponse(type, "utf-8", 200, "OK", HEADERS, ctx.assets.open("kstar-status/$rel"))
        } catch (e: Exception) {
            notFound()
        }
    }

    private fun notFound() =
        WebResourceResponse("text/plain", "utf-8", 404, "Not Found", HEADERS, ByteArrayInputStream(ByteArray(0)))
}
