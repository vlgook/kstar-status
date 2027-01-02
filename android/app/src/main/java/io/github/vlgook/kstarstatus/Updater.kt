package io.github.vlgook.kstarstatus

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Перевірка нової версії: останній реліз у GitHub (vlgook/kstar-status, теги android-vX.Y.Z).
 * Опис змін береться з тексту релізу між позначками <!--uk--> / <!--en--> / <!--end-->.
 */
object Updater {
    const val APK = "https://github.com/vlgook/kstar-status/releases/latest/download/KSTAR-Status.apk"
    private const val API = "https://api.github.com/repos/vlgook/kstar-status/releases/latest"
    private const val CH = "kstar_updates"

    data class Rel(val version: String, val body: String)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kstar_update", Context.MODE_PRIVATE)

    /** Останній відомий реліз; з мережі – не частіше ніж раз на [minGapMs]. Викликати не з головного потоку. */
    fun latest(ctx: Context, minGapMs: Long): Rel? {
        val p = prefs(ctx)
        if (System.currentTimeMillis() - p.getLong("at", 0) >= minGapMs) {
            try {
                val c = URL(API).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 20000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "KSTAR-Status-Android")
                val body = try {
                    if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
                    c.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    c.disconnect()
                }
                val j = JSONObject(body)
                val tag = j.optString("tag_name")
                if (tag.startsWith("android-v")) {
                    p.edit().putString("ver", tag.removePrefix("android-v")).putString("body", j.optString("body"))
                        .putLong("at", System.currentTimeMillis()).apply()
                }
            } catch (e: Exception) {
                p.edit().putLong("at", System.currentTimeMillis() - minGapMs + 30 * 60_000L).apply() // повтор за пів години
            }
        }
        val v = p.getString("ver", "") ?: ""
        return if (v.isEmpty()) null else Rel(v, p.getString("body", "") ?: "")
    }

    /** Новіша за встановлену версію (або null). */
    fun available(ctx: Context, minGapMs: Long): Rel? = latest(ctx, minGapMs)?.takeIf { newer(it.version, BuildConfig.VERSION_NAME) }

    fun newer(a: String, b: String): Boolean {
        fun parts(s: String) = s.split('.', '-').map { it.toIntOrNull() ?: 0 } + listOf(0, 0, 0)
        val x = parts(a); val y = parts(b)
        for (i in 0 until 3) if (x[i] != y[i]) return x[i] > y[i]
        return false
    }

    fun isUk(ctx: Context) = when (Store(ctx).lang) { "uk" -> true; "en" -> false; else -> Locale.getDefault().language == "uk" }

    /** Список змін потрібною мовою, без розмітки Markdown. */
    fun notes(body: String, uk: Boolean): String {
        val m = Regex("<!--\\s*" + (if (uk) "uk" else "en") + "\\s*-->(.*?)<!--", RegexOption.DOT_MATCHES_ALL).find(body)
        val raw = m?.groupValues?.get(1) ?: ""
        return raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("\n") { it.replace(Regex("^[-*]\\s+"), "• ").replace("**", "").replace("`", "") }
    }

    /** Фонова перевірка (раз на добу): сповіщення про нову версію, один раз для кожної версії. */
    fun checkInBackground(ctx: Context) {
        val r = available(ctx, 24 * 3600_000L) ?: return
        val p = prefs(ctx)
        if (p.getString("notified", "") == r.version) return
        if (!Notifier.permitted(ctx)) return
        val uk = isUk(ctx)
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CH, if (uk) "Оновлення застосунку" else "App updates", NotificationManager.IMPORTANCE_DEFAULT)
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = notes(r.body, uk).ifEmpty { if (uk) "Відкрийте застосунок, щоб оновити" else "Open the app to update" }
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat_bolt)
            .setContentTitle((if (uk) "KSTAR Статус: доступна версія " else "KSTAR Status: version ") + r.version + (if (uk) "" else " available"))
            .setContentText(text.lineSequence().firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(20, n) } catch (e: SecurityException) {}
        p.edit().putString("notified", r.version).apply()
    }
}
