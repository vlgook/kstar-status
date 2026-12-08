package io.github.vlgook.kstarstatus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Сповіщення за офіційним графіком: за N хв до відключення і до ввімкнення.
 * Графік вибирається на сторінці статусів (область і черга), звідти приходить адреса файлу джерела.
 * Файл перечитується не частіше ніж раз на годину; події на найближчі ~48 год ставляться будильниками Android.
 */
object GpvAlarms {
    private const val BASE_CODE = 500
    private const val MAX = 40
    private val KYIV: ZoneId = try { ZoneId.of("Europe/Kyiv") } catch (e: Exception) { ZoneId.of("Europe/Kiev") }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kstar_gpv", Context.MODE_PRIVATE)

    /** Налаштування графіка з сторінки статусів: адреса JSON, черга (GPV4.1), назва для тексту. */
    fun setSource(ctx: Context, url: String, group: String, name: String, fmt: String = "dtek", cpu: String = "") {
        val p = prefs(ctx)
        if (p.getString("url", "") == url && p.getString("g", "") == group && p.getString("cpu", "") == cpu) return
        p.edit().putString("url", url).putString("g", group).putString("name", name).putString("fmt", fmt).putString("cpu", cpu)
            .putString("json", "").putLong("at", 0).apply()
        if (url.isEmpty()) cancelAll(ctx)
    }

    /** Svitlo.live: {body: {regions: [{cpu, schedule: {"4.1": {"YYYY-MM-DD": {"HH:MM": 1|2}}}}]}} */
    private fun parseSl(json: String, cpu: String, g: String): List<LongArray> {
        val root = JSONObject(json)
        val b = root.opt("body").let { if (it is String) JSONObject(it) else it as? JSONObject } ?: root
        val regs = b.optJSONArray("regions") ?: return emptyList()
        val out = mutableListOf<LongArray>()
        for (i in 0 until regs.length()) {
            val r = regs.optJSONObject(i) ?: continue
            if (r.optString("cpu") != cpu) continue
            val q = r.optJSONObject("schedule")?.optJSONObject(g.removePrefix("GPV")) ?: break
            for (d in q.keys()) {
                val day = try { java.time.LocalDate.parse(d).atStartOfDay(KYIV) } catch (e: Exception) { continue }
                val slots = q.optJSONObject(d) ?: continue
                for (k in slots.keys()) if (slots.optInt(k) == 2) {
                    val (h, m) = k.split(":").map { it.toIntOrNull() ?: 0 }
                    val a = day.plusHours(h.toLong()).plusMinutes(m.toLong())
                    out.add(longArrayOf(a.toInstant().toEpochMilli(), a.plusMinutes(30).toInstant().toEpochMilli()))
                }
            }
        }
        return merge(out)
    }

    private fun merge(out: List<LongArray>): List<LongArray> {
        val m = mutableListOf<LongArray>()
        out.sortedBy { it[0] }.forEach { v -> val l = m.lastOrNull(); if (l != null && v[0] <= l[1]) l[1] = maxOf(l[1], v[1]) else m.add(v.copyOf()) }
        return m
    }

    /** Відключення (початок, кінець, мс) з файлу джерела для черги [g]; сусідні й через північ злиті. */
    private fun parse(json: String, g: String): List<LongArray> {
        val data = JSONObject(json).optJSONObject("fact")?.optJSONObject("data") ?: return emptyList()
        val out = mutableListOf<LongArray>()
        for (k in data.keys()) {
            val day = k.toLongOrNull() ?: continue
            val h = data.optJSONObject(k)?.optJSONObject(g) ?: continue
            for (i in 1..24) {
                val (a, b) = when (h.optString(i.toString())) {
                    "no" -> 0 to 60; "first" -> 0 to 30; "second" -> 30 to 60; else -> continue
                }
                // початок дня – північ за Києвом (ключ у файлі – Unix-час цієї півночі)
                val start = Instant.ofEpochSecond(day).atZone(KYIV).plusHours((i - 1).toLong())
                out.add(longArrayOf(start.plusMinutes(a.toLong()).toInstant().toEpochMilli(), start.plusMinutes(b.toLong()).toInstant().toEpochMilli()))
            }
        }
        val m = mutableListOf<LongArray>()
        out.sortedBy { it[0] }.forEach { v -> val l = m.lastOrNull(); if (l != null && v[0] <= l[1]) l[1] = maxOf(l[1], v[1]) else m.add(v.copyOf()) }
        return m
    }

    /** Викликається з фонового оновлення і після зміни налаштувань. Мережа – не з головного потоку. */
    fun refresh(ctx: Context, force: Boolean = false) {
        val p = prefs(ctx)
        val url = p.getString("url", "") ?: ""
        val g = p.getString("g", "") ?: ""
        if (url.isEmpty() || g.isEmpty()) { cancelAll(ctx); return }
        var json = p.getString("json", "") ?: ""
        if (force || json.isEmpty() || System.currentTimeMillis() - p.getLong("at", 0) > 60 * 60_000L) {
            try {
                val c = URL(url + "?t=" + System.currentTimeMillis() / 600_000).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 20000
                json = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                p.edit().putString("json", json).putLong("at", System.currentTimeMillis()).apply()
            } catch (e: Exception) { if (json.isEmpty()) return }
        }
        val fmt = p.getString("fmt", "dtek") ?: "dtek"
        schedule(ctx, try { if (fmt == "sl") parseSl(json, p.getString("cpu", "") ?: "", g) else parse(json, g) } catch (e: Exception) { emptyList() })
    }

    private fun schedule(ctx: Context, outages: List<LongArray>) {
        cancelAll(ctx)
        val cfg = Settings.load(ctx)
        if (!cfg.schedOff && !cfg.schedOn) return
        val uk = Updater.isUk(ctx)
        val lead = cfg.schedLead * 60_000L
        val now = System.currentTimeMillis()
        val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(KYIV)
        fun end(ms: Long) = hm.format(Instant.ofEpochMilli(ms)).let { if (it == "00:00") "24:00" else it }
        val ev = mutableListOf<Triple<Long, String, String>>()
        outages.forEach { o ->
            val len = ((o[1] - o[0]) / 60_000).toInt()
            val d = if (len >= 60) "${len / 60} " + (if (uk) "год" else "h") + (if (len % 60 > 0) " ${len % 60} " + (if (uk) "хв" else "min") else "") else "$len " + (if (uk) "хв" else "min")
            if (cfg.schedOff && o[0] - lead > now) ev.add(Triple(o[0] - lead,
                if (uk) "Через ${cfg.schedLead} хв відключення за графіком" else "Scheduled outage in ${cfg.schedLead} min",
                (if (uk) "Без світла ${hm.format(Instant.ofEpochMilli(o[0]))}–${end(o[1])} ($d)" else "Off ${hm.format(Instant.ofEpochMilli(o[0]))}–${end(o[1])} ($d)")))
            if (cfg.schedOn && o[1] - lead > now && o[1] - lead > o[0]) ev.add(Triple(o[1] - lead,
                if (uk) "Через ${cfg.schedLead} хв світло за графіком" else "Power back in ${cfg.schedLead} min by the schedule",
                if (uk) "Відключення за графіком до ${end(o[1])}" else "Scheduled outage until ${end(o[1])}"))
        }
        val am = ctx.getSystemService(AlarmManager::class.java)
        ev.filter { it.first < now + 48 * 3600_000L }.sortedBy { it.first }.take(MAX).forEachIndexed { i, e ->
            val it = Intent(ctx, GpvAlarmReceiver::class.java).putExtra("title", e.second).putExtra("text", e.third).putExtra("at", e.first)
            val pi = PendingIntent.getBroadcast(ctx, BASE_CODE + i, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.first, pi)
        }
        prefs(ctx).edit().putInt("n", minOf(ev.size, MAX)).apply()
    }

    fun cancelAll(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (i in 0 until MAX) {
            val pi = PendingIntent.getBroadcast(ctx, BASE_CODE + i, Intent(ctx, GpvAlarmReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE) ?: continue
            am.cancel(pi); pi.cancel()
        }
    }
}

class GpvAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // будильник міг спрацювати із запізненням (режим сну) – застарілі не показуємо
        if (System.currentTimeMillis() - intent.getLongExtra("at", 0) > 25 * 60_000L) return
        val cfg = Settings.load(ctx)
        Notifier.postSchedule(ctx, intent.getStringExtra("title") ?: return, intent.getStringExtra("text") ?: "", cfg.isQuietNow())
    }
}
