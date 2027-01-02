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
 * мережа відсутня довше заданого часу, мережа повернулась (лише після такого відключення), мережі немає всупереч графіку,
 * батарея не встигне зарядитися до наступного відключення, SoC перетнув нижні пороги або верхній.
 * Пороги й перемикачі – у [Settings].
 * Що вже повідомлено, зберігається окремо від стану, щоб не повторюватись.
 */
object Notifier {
    private const val CH = "kstar_alerts"
    private const val CH_QUIET = "kstar_quiet"

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val uk = isUk(ctx)
        val ch = NotificationChannel(CH, if (uk) "Мережа і батарея" else "Grid and battery", NotificationManager.IMPORTANCE_HIGH)
        ch.description = if (uk) "Відключення й повернення мережі, рівень заряду батареї" else "Grid outages and restores, battery level"
        val q = NotificationChannel(CH_QUIET, if (uk) "Тихі години" else "Quiet hours", NotificationManager.IMPORTANCE_LOW)
        q.description = if (uk) "Ті самі сповіщення без звуку в тихі години" else "The same notifications, silent during quiet hours"
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(ch, q))
    }

    private fun isUk(ctx: Context) = when (Store(ctx).lang) { "uk" -> true; "en" -> false; else -> Locale.getDefault().language == "uk" }

    fun check(ctx: Context, s: JSONObject) {
        val p = ctx.getSharedPreferences("kstar_notify", Context.MODE_PRIVATE)
        val sid = s.optString("sid")
        if (sid.isEmpty()) return
        // інша станція – починаємо спочатку, без сповіщень про поточний стан (але зберігаємо weekSent)
        if (p.getString("sid", "") != sid) {
            val weekSent = p.getString("weekSent", "") ?: ""
            p.edit().clear().putString("sid", sid).putString("weekSent", weekSent).apply()
        }

        val cfg = Settings.load(ctx)
        val quiet = cfg.isQuietNow()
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
            if (!p.getBoolean("offNotified", false) && now - begin >= cfg.offMin * 60_000L) {
                if (p.contains("init") && cfg.off) post(ctx, 1, t("Мережі немає", "Grid down"),
                    t("Відключення з ", "Outage since ") + hm.format(Instant.ofEpochMilli(begin)) + soc(s, uk) + outlook(s, begin, now, uk), quiet)
                e.putBoolean("offNotified", true)
            }
        } else {
            if (p.getBoolean("offNotified", false)) {
                val begin = p.getLong("offStart", 0)
                val mins = if (begin > 0) ((tData - begin) / 60_000L).toInt() else -1
                if (cfg.back) post(ctx, 1, t("Мережа повернулась", "Grid is back"),
                    (if (mins > 0) t("Без світла було ", "Outage lasted ") + dur(mins, uk) else "") + soc(s, uk), quiet)
            }
            e.putBoolean("offNotified", false).remove("offStart")
        }

        // світло є, але до наступного відключення за графіком батарея не встигне зарядитися (менше 80%)
        if (!island && cfg.chgWarn) try {
            val plan = GpvAlarms.plan(ctx)
            val soc = s.optDouble("soc", Double.NaN); val cap = s.optDouble("cap", 0.0)
            val chg = s.optDouble("chgW", 1500.0).takeIf { it > 100 } ?: 1500.0
            val tgt = s.optDouble("tgt", 100.0); val load = s.optDouble("load", 0.0); val floor = s.optDouble("floor", 10.0)
            val nxt = plan?.first?.filter { it[0] > now }?.minByOrNull { it[0] }
            if (nxt != null && !soc.isNaN() && cap > 0 && p.getLong("chgWarnA", 0) != nxt[0]) {
                val atA = minOf(maxOf(soc, tgt), soc + chg * (nxt[0] - now) / 3_600_000.0 / (cap * 1000) * 100)
                if (atA < 80 && atA < tgt - 5) {
                    val atB = atA - load * (nxt[1] - nxt[0]) / 3_600_000.0 / (cap * 1000) * 100
                    val a = hm.format(Instant.ofEpochMilli(nxt[0])); val b = hm.format(Instant.ofEpochMilli(nxt[1])).let { if (it == "00:00") "24:00" else it }
                    val tail = if (load > 20 && atB <= floor + 2) t(" Її може не вистачити до кінця відключення о $b.", " It may not last until the outage ends at $b.")
                               else if (load > 20) t(" На кінець відключення о $b залишиться ≈ ${atB.roundToInt()}%.", " About ${atB.roundToInt()}% will be left when it ends at $b.") else ""
                    post(ctx, 6, t("Батарея не встигне зарядитися", "Battery won’t fully charge"),
                        t("До відключення о $a батарея зарядиться лише до ≈ ${atA.roundToInt()}%.", "By the outage at $a the battery will reach only ≈ ${atA.roundToInt()}%.") + tail, quiet)
                    e.putLong("chgWarnA", nxt[0])
                }
            }
        } catch (x: Exception) {}

        // мережі немає, хоча за графіком має бути: 60 хв після планового ввімкнення або 30 хв від початку позапланового відключення
        if (island && cfg.unpl) try {
            val plan = GpvAlarms.plan(ctx)
            val begin = since ?: p.getLong("offStart", 0).takeIf { it > 0 }
            if (plan != null && begin != null && p.getLong("planN", 0) != begin) {
                val (outs, att) = plan
                val inPlanNow = outs.any { now >= it[0] && now < it[1] }
                val endP = outs.filter { it[1] > begin && it[1] <= now }.maxOfOrNull { it[1] }
                val startedPlanned = outs.any { begin >= it[0] - 15 * 60_000L && begin < it[1] }
                var title: String? = null; var body = ""
                if (!inPlanNow && endP != null && now - endP >= 60 * 60_000L) {
                    title = t("Світло мало повернутися о ", "Power was due back at ") + hm.format(Instant.ofEpochMilli(endP))
                    body = t("Мережі немає з ", "Grid down since ") + hm.format(Instant.ofEpochMilli(begin)) +
                        t(", графік уже порушено на ", ", the schedule is off by ") + dur(((now - endP) / 60_000L).toInt(), uk) + ". "
                } else if (!inPlanNow && endP == null && !startedPlanned && now - begin >= 30 * 60_000L) {
                    title = t("Відключення поза графіком", "Outage outside the schedule")
                    body = t("Мережі немає з ", "Grid down since ") + hm.format(Instant.ofEpochMilli(begin)) +
                        t(", хоча за графіком світло має бути. ", ", although the schedule says power should be on. ")
                }
                if (title != null) {
                    if (att == "EMERGENCY") body += t("Оператор повідомляє про екстрені відключення: графіки зараз можуть не діяти. ", "The operator reports emergency outages: schedules may not apply now. ")
                    else if (att.isNotEmpty()) body += t("Оператор: ", "Operator: ") + att.take(240).let { if (att.length > 240) "$it…" else it } + " "
                    body += t("Перевірте причину в енергокомпанії: на сайті, у чат-боті чи на гарячій лінії.", "Check the reason with your utility: website, chatbot or hotline.")
                    post(ctx, 5, title, body, quiet)
                    e.putLong("planN", begin)
                }
            }
        } catch (x: Exception) {}

        // батарея (з запасом, щоб коливання біля порогу не давали повторів)
        val v = s.optDouble("soc", Double.NaN)
        if (!v.isNaN()) {
            val first = !p.contains("init")
            fun band(key: String, on: Boolean, hit: Boolean, reset: Boolean, wasReset: Boolean, id: Int, title: String, text: String, silent: Boolean) {
                val already = !wasReset && p.getBoolean(key, false)
                if (hit && !already) { if (!first && on) post(ctx, id, title, text, silent); e.putBoolean(key, true) }
                else if (reset || wasReset) e.putBoolean(key, false)
            }
            val pct = "${v.roundToInt()}%"
            val l1 = cfg.low1Pct; val l2 = cfg.low2Pct; val f = cfg.fullPct
            // пороги змінились у налаштуваннях – скидаємо «вже повідомлено» для них одразу в цьому циклі
            val rL1 = p.getInt("l1", l1) != l1
            val rL2 = p.getInt("l2", l2) != l2
            val rF = p.getInt("f", f) != f
            e.putInt("l1", l1).putInt("l2", l2).putInt("f", f)
            // низький заряд лунає і в тихі години
            band("low1", cfg.low1, v <= l1, v >= l1 + 5, rL1, 2, t("Батарея $pct", "Battery $pct"), t("Заряд опустився до $l1%", "Charge dropped to $l1%") + runtime(s, uk), false)
            band("low2", cfg.low2, v <= l2, v >= l2 + 5, rL2, 3, t("Батарея $pct", "Battery $pct"), t("Заряд опустився до $l2%", "Charge dropped to $l2%") + runtime(s, uk), false)
            band("full", cfg.full, v >= f, v <= f - 5, rF, 4, t("Батарея $pct", "Battery $pct"), t("Батарея заряджена до $f%", "Battery charged to $f%"), quiet)
        }
        e.putBoolean("init", true).apply()
    }

    /** Чи вистачить батареї: звичайна тривалість таких відключень проти запасу при середньому навантаженні. */
    internal fun outlook(s: JSONObject, begin: Long, now: Long, uk: Boolean): String {
        val med = s.optInt("typMed", 0)
        if (med <= 0) return ""
        fun t(u: String, e: String) = if (uk) u else e
        var out = ". " + t("Зазвичай такі відключення тривають ~", "Such outages usually last ~") + dur(med, uk)
        val left = med - ((now - begin) / 60_000L).toInt()
        val v = s.optDouble("soc", Double.NaN); val load = s.optDouble("load", 0.0); val cap = s.optDouble("cap", 0.0)
        if (!v.isNaN() && load > 20 && cap > 0) {
            val rt = ((v - s.optDouble("floor", 10.0)).coerceAtLeast(0.0) / 100 * cap * 1000 / load * 60).toInt()
            out += t("; запасу ≈ ", "; runtime ≈ ") + dur(rt, uk)
            if (left > 0) out += when {
                rt >= left * 1.5 -> t(", вистачить із запасом", ", enough to spare")
                rt >= left -> t(", впритул – краще зменшити навантаження", ", just about – better reduce the load")
                else -> t(", може не вистачити – зменшіть навантаження", ", may run out – reduce the load")
            }
        }
        return "$out."
    }

    internal fun soc(s: JSONObject, uk: Boolean): String {
        val v = s.optDouble("soc", Double.NaN)
        return if (v.isNaN()) "" else (if (uk) " · батарея " else " · battery ") + "${v.roundToInt()}%"
    }

    internal fun runtime(s: JSONObject, uk: Boolean): String {
        val v = s.optDouble("soc", Double.NaN); val load = s.optDouble("load", 0.0); val cap = s.optDouble("cap", 0.0)
        if (v.isNaN() || load <= 20 || cap <= 0 || !s.optBoolean("island")) return ""
        val m = ((v - s.optDouble("floor", 10.0)).coerceAtLeast(0.0) / 100 * cap * 1000 / load * 60).toInt()
        return (if (uk) ", запас ≈ " else ", runtime ≈ ") + dur(m, uk)
    }

    internal fun dur(m: Int, uk: Boolean) =
        if (m >= 60) "${m / 60} " + (if (uk) "год" else "h") + (if (m % 60 > 0) " ${m % 60} " + (if (uk) "хв" else "min") else "")
        else "$m " + (if (uk) "хв" else "min")

    /** Тестове сповіщення з екрана налаштувань: показує, чи дозволені сповіщення і як вони виглядають. */
    fun test(ctx: Context) {
        val uk = isUk(ctx)
        val s = Store(ctx).state
        post(ctx, 9, if (uk) "KSTAR: тестове сповіщення" else "KSTAR: test notification",
            (if (uk) "Сповіщення працюють" else "Notifications work") + soc(s, uk), Settings.load(ctx).isQuietNow())
    }

    /** Сповіщення за графіком (з будильника GpvAlarms). */
    fun postSchedule(ctx: Context, title: String, text: String, silent: Boolean) = post(ctx, 30 + (title.hashCode() and 7), title, text, silent)

    fun postWeekly(ctx: Context, title: String, text: String) = post(ctx, 50, title, text, Settings.load(ctx).isQuietNow())

    fun postGpvChange(ctx: Context, title: String, text: String, silent: Boolean) = post(ctx, 40, title, text, silent)

    fun permitted(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun post(ctx: Context, id: Int, title: String, text: String, silent: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, if (silent) CH_QUIET else CH)
            .setSmallIcon(R.drawable.ic_stat_bolt)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (silent) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) {}
    }
}
