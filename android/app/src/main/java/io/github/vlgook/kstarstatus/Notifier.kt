package io.github.vlgook.kstarstatus

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Сповіщення за станом станції (перевіряється разом з оновленням віджета, тобто приблизно раз на 15 хв):
 * мережа відсутня понад 5 хв, мережа повернулась (лише після такого відключення),
 * SoC опустився до 30% і до 15%, SoC досяг 95%.
 * Що вже повідомлено, зберігається окремо від стану, щоб не повторюватись.
 */
object Notifier {
    private const val CH = "kstar_alerts"
    private const val OUTAGE_MIN = 5

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val uk = isUk(ctx)
        val ch = NotificationChannel(CH, if (uk) "Мережа і батарея" else "Grid and battery", NotificationManager.IMPORTANCE_HIGH)
        ch.description = if (uk) "Відключення й повернення мережі, рівень заряду батареї" else "Grid outages and restores, battery level"
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun isUk(ctx: Context) = when (Store(ctx).lang) { "uk" -> true; "en" -> false; else -> Locale.getDefault().language == "uk" }

    fun check(ctx: Context, s: JSONObject) {
        val p = ctx.getSharedPreferences("kstar_notify", Context.MODE_PRIVATE)
        val sid = s.optString("sid")
        if (sid.isEmpty()) return
        // інша станція – починаємо спочатку, без сповіщень про поточний стан
        if (p.getString("sid", "") != sid) p.edit().clear().putString("sid", sid).apply()

        val uk = isUk(ctx)
        fun t(u: String, e: String) = if (uk) u else e
        val now = System.currentTimeMillis()
        val tData = s.optLong("tData", 0)
        if (tData <= 0 || now - tData > 15 * 60_000L) return // дані застарілі – нічого не вирішуємо
        val tz = Api.zone(s.optString("tz", "Europe/Kiev"))
        val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(tz)
        val e = p.edit()

        // мережа
        val island = s.optBoolean("island")
        val since = s.optLong("since", 0).takeIf { it > 0 }
        if (island) {
            val start = p.getLong("offStart", 0).takeIf { it > 0 } ?: (since ?: tData).also { e.putLong("offStart", it) }
            val begin = since ?: start
            if (!p.getBoolean("offNotified", false) && now - begin >= OUTAGE_MIN * 60_000L) {
                if (p.contains("init")) post(ctx, 1, t("Мережі немає", "Grid down"),
                    t("Відключення з ", "Outage since ") + hm.format(Instant.ofEpochMilli(begin)) + soc(s, uk))
                e.putBoolean("offNotified", true)
            }
        } else {
            if (p.getBoolean("offNotified", false)) {
                val begin = p.getLong("offStart", 0)
                val mins = if (begin > 0) ((tData - begin) / 60_000L).toInt() else -1
                post(ctx, 1, t("Мережа повернулась", "Grid is back"),
                    (if (mins > 0) t("Без світла було ", "Outage lasted ") + dur(mins, uk) else "") + soc(s, uk))
            }
            e.putBoolean("offNotified", false).remove("offStart")
        }

        // батарея (з запасом, щоб коливання біля порогу не давали повторів)
        val v = s.optDouble("soc", Double.NaN)
        if (!v.isNaN()) {
            val first = !p.contains("init")
            fun band(key: String, hit: Boolean, reset: Boolean, id: Int, title: String, text: String) {
                if (hit && !p.getBoolean(key, false)) { if (!first) post(ctx, id, title, text); e.putBoolean(key, true) }
                else if (reset) e.putBoolean(key, false)
            }
            val pct = "${v.roundToInt()}%"
            band("low30", v <= 30, v >= 35, 2, t("Батарея $pct", "Battery $pct"), t("Заряд опустився до 30%", "Charge dropped to 30%") + runtime(s, uk))
            band("low15", v <= 15, v >= 20, 3, t("Батарея $pct", "Battery $pct"), t("Заряд опустився до 15%", "Charge dropped to 15%") + runtime(s, uk))
            band("full95", v >= 95, v <= 90, 4, t("Батарея $pct", "Battery $pct"), t("Батарея заряджена до 95%", "Battery charged to 95%"))
        }
        e.putBoolean("init", true).apply()
    }

    private fun soc(s: JSONObject, uk: Boolean): String {
        val v = s.optDouble("soc", Double.NaN)
        return if (v.isNaN()) "" else (if (uk) " · батарея " else " · battery ") + "${v.roundToInt()}%"
    }

    private fun runtime(s: JSONObject, uk: Boolean): String {
        val v = s.optDouble("soc", Double.NaN); val load = s.optDouble("load", 0.0); val cap = s.optDouble("cap", 0.0)
        if (v.isNaN() || load <= 20 || cap <= 0 || !s.optBoolean("island")) return ""
        val m = ((v - s.optDouble("floor", 10.0)).coerceAtLeast(0.0) / 100 * cap * 1000 / load * 60).toInt()
        return (if (uk) ", запас ≈ " else ", runtime ≈ ") + dur(m, uk)
    }

    private fun dur(m: Int, uk: Boolean) =
        if (m >= 60) "${m / 60} " + (if (uk) "год" else "h") + (if (m % 60 > 0) " ${m % 60} " + (if (uk) "хв" else "min") else "")
        else "$m " + (if (uk) "хв" else "min")

    private fun post(ctx: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat_bolt)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) {}
    }
}
