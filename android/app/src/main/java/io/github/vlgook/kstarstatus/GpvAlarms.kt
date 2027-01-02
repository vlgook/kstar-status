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
 * Файл перечитується приблизно раз на 30 хв; події на найближчі ~48 год ставляться будильниками Android.
 */
object GpvAlarms {
    private const val BASE_CODE = 500
    private const val MAX = 40
    val KYIV: ZoneId = try { ZoneId.of("Europe/Kyiv") } catch (e: Exception) { ZoneId.of("Europe/Kiev") }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kstar_gpv", Context.MODE_PRIVATE)

    // звідки застосунок у фоні бере графік: лише ці джерела зі сторінки статусів, інші адреси відкидаємо
    private val SOURCES = listOf(
        "https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/",
        "https://raw.githubusercontent.com/yaroslav2901/OE_OUTAGE_DATA/main/data/",
    )
    private const val SL_API = "https://dtek-api.svitlo-proxy.workers.dev/"
    private val FILE = Regex("^[A-Za-z0-9_-]{1,64}\\.json$")
    private val GROUP = Regex("^GPV[0-9.]{1,8}$")

    /** Адреса графіка з дозволеного джерела (порожня – графік вимкнено). */
    fun allowedUrl(url: String): Boolean {
        if (url.isEmpty() || url == SL_API) return true
        val p = SOURCES.firstOrNull { url.startsWith(it) } ?: return false
        return FILE.matches(url.removePrefix(p))
    }

    private val lock = Any()

    /** Налаштування графіка з сторінки статусів: адреса JSON, черга (GPV4.1), назва для тексту. */
    fun setSource(ctx: Context, url: String, group: String, name: String, fmt: String = "dtek", cpu: String = "") {
        // сторінка працює в домені порталу: чужа адреса чи черга не повинна потрапити у фонові запити застосунку
        if (!allowedUrl(url) || (group.isNotEmpty() && !GROUP.matches(group))) return
        val p = prefs(ctx)
        if (p.getString("url", "") == url && p.getString("g", "") == group && p.getString("cpu", "") == cpu) {
            if (p.getString("name", "") != name) p.edit().putString("name", name).apply()
            return
        }
        p.edit().putString("url", url).putString("g", group).putString("name", name).putString("fmt", fmt).putString("cpu", cpu)
            .putString("json", "").putLong("at", 0).putString("sig", "").putString("log", "[]")
            .putString("planned", "[]").putString("planDays", "").putString("att", "").apply()
        if (url.isEmpty()) cancelAll(ctx)
    }

    /** Svitlo.live: {body: {regions: [{cpu, schedule: {"4.1": {"YYYY-MM-DD": {"HH:MM": 1|2}}}}]}} */
    internal fun parseSl(json: String, cpu: String, g: String): List<LongArray> {
        val root = JSONObject(json)
        val b = root.opt("body").let { if (it is String) JSONObject(it) else it as? JSONObject } ?: root
        val regs = b.optJSONArray("regions") ?: return emptyList()
        val out = mutableListOf<LongArray>()
        for (i in 0 until regs.length()) {
            val r = regs.optJSONObject(i) ?: continue
            if (r.optString("cpu") != cpu) continue
            val q = r.optJSONObject("schedule")?.optJSONObject(g.removePrefix("GPV")) ?: break
            for (d in q.keys()) {
                val date = try { java.time.LocalDate.parse(d) } catch (e: Exception) { continue }
                val slots = q.optJSONObject(d) ?: continue
                for (k in slots.keys()) if (slots.optInt(k) == 2) {
                    val parts = k.split(":")
                    if (parts.size != 2) continue
                    val h = parts[0].toIntOrNull() ?: continue
                    val m = parts[1].toIntOrNull() ?: continue
                    if (h !in 0..23 || m !in 0..59) continue
                    val a = date.atTime(h, m).atZone(KYIV)
                    val end = if (h == 23 && m == 30) date.plusDays(1).atStartOfDay(KYIV) else a.plusMinutes(30)
                    val aMs = a.toInstant().toEpochMilli(); val bMs = end.toInstant().toEpochMilli()
                    if (bMs > aMs) out.add(longArrayOf(aMs, bMs))
                }
            }
        }
        return merge(out)
    }

    /** Дні (YYYY-MM-DD), на які в джерелі є графік для черги [g] – зокрема й без жодного відключення. */
    internal fun days(json: String, fmt: String, g: String, cpu: String): Set<String> {
        val out = mutableSetOf<String>()
        if (fmt == "sl") {
            val root = JSONObject(json)
            val b = root.opt("body").let { if (it is String) JSONObject(it) else it as? JSONObject } ?: root
            val regs = b.optJSONArray("regions") ?: return out
            for (i in 0 until regs.length()) {
                val r = regs.optJSONObject(i) ?: continue
                if (r.optString("cpu") != cpu) continue
                r.optJSONObject("schedule")?.optJSONObject(g.removePrefix("GPV"))?.keys()?.forEach { out.add(it) }
            }
        } else {
            val data = JSONObject(json).optJSONObject("fact")?.optJSONObject("data") ?: return out
            for (k in data.keys()) {
                val sec = k.toLongOrNull() ?: continue
                if (data.optJSONObject(k)?.optJSONObject(g) != null) out.add(Instant.ofEpochSecond(sec).atZone(KYIV).toLocalDate().toString())
            }
        }
        return out
    }

    /** Відключення дня текстом: «07:00–13:30, 16:30–21:00» – так само, як на сторінці статусів. */
    internal fun dayText(day: String, outages: List<LongArray>): String {
        val d0 = java.time.LocalDate.parse(day).atStartOfDay(KYIV).toInstant().toEpochMilli()
        val d1 = java.time.LocalDate.parse(day).plusDays(1).atStartOfDay(KYIV).toInstant().toEpochMilli()
        val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(KYIV)
        return outages.filter { it[1] > d0 && it[0] < d1 }.joinToString(", ") {
            val a = maxOf(it[0], d0); val b = minOf(it[1], d1)
            hm.format(Instant.ofEpochMilli(a)) + "–" + (if (b >= d1) "24:00" else hm.format(Instant.ofEpochMilli(b)))
        }
    }

    /**
     * Порівнює графік на сьогодні й завтра з тим, що бачили минулого разу: зміна або перша публікація «на завтра»
     * пишеться в журнал (його показує сторінка) і, якщо ввімкнено, дає сповіщення без подробиць.
     */
    private fun trackChanges(ctx: Context, present: Set<String>, outages: List<LongArray>) {
        val p = prefs(ctx)
        val today = java.time.LocalDate.now(KYIV).toString()
        val tom = java.time.LocalDate.now(KYIV).plusDays(1).toString()
        val old = try { JSONObject(p.getString("sig", "") ?: "") } catch (e: Exception) { null }
        val now = JSONObject()
        listOf(today, tom).filter { it in present }.forEach { now.put(it, dayText(it, outages)) }
        val log = try { org.json.JSONArray(p.getString("log", "[]")) } catch (e: Exception) { org.json.JSONArray() }
        var chg = false; var pub = false
        if (old != null) {
            for (d in listOf(today, tom)) {
                if (!now.has(d)) continue
                val b = now.getString(d)
                if (old.has(d)) {
                    val a = old.getString(d)
                    if (a != b) { chg = true; log.put(JSONObject().put("at", System.currentTimeMillis()).put("d", d).put("k", "chg").put("a", a).put("b", b)) }
                } else if (d == tom && old.has(today)) {
                    pub = true; log.put(JSONObject().put("at", System.currentTimeMillis()).put("d", d).put("k", "pub").put("a", "").put("b", b))
                }
            }
        }
        // журнал: лише вчора-сьогодні-завтра, не більше 30 записів
        val keep = org.json.JSONArray(); val from = java.time.LocalDate.now(KYIV).minusDays(1).toString()
        val items = (0 until log.length()).mapNotNull { log.optJSONObject(it) }.filter { it.optString("d") >= from }.takeLast(30)
        items.forEach { keep.put(it) }
        // старі дні не тримаємо: інакше «сьогодні» після півночі порівнювалося б із позавчора
        p.edit().putString("sig", now.toString()).putString("log", keep.toString()).apply()
        if ((chg || pub) && Settings.load(ctx).schedChg) {
            val uk = Updater.isUk(ctx)
            Notifier.postGpvChange(ctx,
                if (chg) (if (uk) "Графік відключень змінено" else "Outage schedule changed")
                else (if (uk) "Опубліковано графік на завтра" else "Tomorrow’s schedule published"),
                (if (uk) "Відкрийте застосунок, щоб переглянути" else "Open the app to see it") +
                    (p.getString("name", "")?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
                Settings.load(ctx).isQuietNow())
        }
    }

    /** Повідомлення оператора з джерела: текст DTEK-дзеркала або позначка «екстрені відключення» Svitlo.live. */
    private fun attention(json: String, fmt: String, cpu: String): String {
        val root = JSONObject(json)
        if (fmt == "sl") {
            val b = root.opt("body").let { if (it is String) JSONObject(it) else it as? JSONObject } ?: root
            val regs = b.optJSONArray("regions") ?: return ""
            for (i in 0 until regs.length()) {
                val r = regs.optJSONObject(i) ?: continue
                if (r.optString("cpu") == cpu) {
                    val em = r.opt("emergency")
                    return if (em == null || em == JSONObject.NULL || em == false || em == "" || em == 0) "" else "EMERGENCY"
                }
            }
            return ""
        }
        val a = root.opt("attention")
        return (if (a is JSONObject) a.optString("text") else if (a is String) a else "").trim()
    }

    /**
     * Графік для перевірки мережі: відключення, повідомлення оператора. null – графік не вибрано,
     * дані старші за 6 год або на сьогодні графіка немає (тоді не можна сказати, «поза графіком» чи ні).
     */
    fun plan(ctx: Context): Pair<List<LongArray>, String>? {
        val p = prefs(ctx)
        if ((p.getString("url", "") ?: "").isEmpty()) return null
        if (System.currentTimeMillis() - p.getLong("at", 0) > 6 * 3600_000L) return null
        val today = java.time.LocalDate.now(KYIV).toString()
        if (today !in (p.getString("planDays", "") ?: "").split(",")) return null
        val arr = try { org.json.JSONArray(p.getString("planned", "[]")) } catch (e: Exception) { return null }
        val out = (0 until arr.length()).mapNotNull { arr.optJSONArray(it) }.map { longArrayOf(it.optLong(0), it.optLong(1)) }
        return out to (p.getString("att", "") ?: "")
    }

    /**
     * Наступна зміна за графіком для віджета: «світло о 13:00», «відкл. о 18:00», «відкл. завтра 08:00»,
     * «поза графіком». null – графік не вибрано, застарів або подій попереду немає.
     */
    fun nextChange(ctx: Context, island: Boolean, uk: Boolean): String? {
        val p = prefs(ctx)
        if ((p.getString("url", "") ?: "").isEmpty()) return null
        if (System.currentTimeMillis() - p.getLong("at", 0) > 6 * 3600_000L) return null
        val days = (p.getString("planDays", "") ?: "").split(",")
        val today = java.time.LocalDate.now(KYIV)
        if (today.toString() !in days) return null
        val arr = try { org.json.JSONArray(p.getString("planned", "[]")) } catch (e: Exception) { return null }
        val outs = (0 until arr.length()).mapNotNull { arr.optJSONArray(it) }.map { longArrayOf(it.optLong(0), it.optLong(1)) }.sortedBy { it[0] }
        val now = System.currentTimeMillis()
        val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(KYIV)
        fun at(ms: Long): String {
            val d = Instant.ofEpochMilli(ms).atZone(KYIV).toLocalDate()
            val time = hm.format(Instant.ofEpochMilli(ms))
            return when (d) {
                today -> time
                today.plusDays(1) -> (if (uk) "завтра " else "tomorrow ") + time
                else -> Instant.ofEpochMilli(ms).atZone(KYIV).format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
            }
        }
        val cur = outs.firstOrNull { now >= it[0] && now < it[1] }
        // кінець відомого графіка: якщо завтра ще не опубліковано, «світло о 24:00» може бути неправдою
        val known = (if (today.plusDays(1).toString() in days) today.plusDays(2) else today.plusDays(1)).atStartOfDay(KYIV).toInstant().toEpochMilli()
        return if (island) {
            when {
                cur != null && cur[1] < known -> (if (uk) "світло о " else "power at ") + at(cur[1])
                cur != null -> null
                else -> if (uk) "поза графіком" else "unscheduled"
            }
        } else {
            when {
                cur != null -> (if (uk) "за графіком відкл. до " else "scheduled off till ") + at(cur[1])
                else -> outs.firstOrNull { it[0] > now }?.let { (if (uk) "відкл. о " else "outage at ") + at(it[0]) }
            }
        }
    }

    /** Графік на сьогодні для високого віджета: 48 півгодин (true – без світла) і частка доби, що минула. */
    fun todaySlots(ctx: Context): Pair<BooleanArray, Double>? {
        val (outs, _) = plan(ctx) ?: return null
        val today = java.time.LocalDate.now(KYIV)
        val off = BooleanArray(48) { i ->
            val a = today.atTime(i / 2, (i % 2) * 30).atZone(KYIV).toInstant().toEpochMilli()
            val b = (if (i == 47) today.plusDays(1).atStartOfDay(KYIV)
                     else today.atTime((i + 1) / 2, ((i + 1) % 2) * 30).atZone(KYIV)).toInstant().toEpochMilli()
            b > a && outs.any { minOf(it[1], b) - maxOf(it[0], a) >= (b - a) / 2 }
        }
        val nowZ = java.time.ZonedDateTime.now(KYIV)
        return off to (nowZ.hour * 60 + nowZ.minute) / 1440.0
    }

    /**
     * Для високого віджета, як у застосунках графіків: «Світло є до 10:00 · далі без світла до 17:00»
     * або «Без світла до 13:00 · далі світло до 18:00». null – графік не вибрано чи застарів.
     */
    fun spanText(ctx: Context, uk: Boolean): String? {
        val (outs0, _) = plan(ctx) ?: return null
        val outs = outs0.sortedBy { it[0] }
        val p = prefs(ctx)
        val days = (p.getString("planDays", "") ?: "").split(",")
        val today = java.time.LocalDate.now(KYIV)
        // кінець відомого графіка: опублікований завтрашній день або північ
        val known = (if (today.plusDays(1).toString() in days) today.plusDays(2) else today.plusDays(1)).atStartOfDay(KYIV).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(KYIV)
        fun at(ms: Long): String {
            if (ms >= known) return ""
            val d = Instant.ofEpochMilli(ms).atZone(KYIV).toLocalDate()
            val tm = hm.format(Instant.ofEpochMilli(ms))
            return if (d == today) tm else (if (uk) "завтра " else "tomorrow ") + tm
        }
        fun till(ms: Long) = at(ms).let { if (it.isEmpty()) "" else (if (uk) " до " else " till ") + it }
        val cur = outs.firstOrNull { now >= it[0] && now < it[1] }
        return if (cur != null) {
            val nxt = outs.firstOrNull { it[0] > cur[1] }
            (if (uk) "Без світла" else "No power") + till(cur[1]) +
                (if (cur[1] < known) " · " + (if (uk) "далі світло" else "then power") + till(nxt?.get(0) ?: known) else "")
        } else {
            val nxt = outs.firstOrNull { it[0] > now }
            if (nxt == null) (if (uk) "Світло є, відключень за графіком більше немає" else "Power on, no more scheduled outages")
            else (if (uk) "Світло є" else "Power on") + till(nxt[0]) + " · " + (if (uk) "далі без світла" else "then off") + till(nxt[1])
        }
    }

    /**
     * Те саме, що spanText, але з урахуванням фактичного стану мережі: якщо світло дали раніше чи вимкнули
     * всупереч графіку, рядок починається з «За графіком…», щоб не суперечити тому, що бачить людина.
     */
    fun spanFor(ctx: Context, uk: Boolean, island: Boolean): String? {
        val s = spanText(ctx, uk) ?: return null
        val offNow = s.startsWith("Без світла") || s.startsWith("No power")
        val onNow = s.startsWith("Світло є") || s.startsWith("Power on")
        return when {
            !island && offNow -> if (uk) "За графіком без світла" + s.removePrefix("Без світла") else "Scheduled: no power" + s.removePrefix("No power")
            island && onNow -> if (uk) "За графіком світло є" + s.removePrefix("Світло є") else "Scheduled: power on" + s.removePrefix("Power on")
            else -> s
        }
    }

    /** Номер черги для підписів («4.1») або порожньо. */
    fun queue(ctx: Context): String {
        val p = prefs(ctx)
        if ((p.getString("url", "") ?: "").isEmpty()) return ""
        return Regex("\\d+(\\.\\d+)?").find(p.getString("g", "") ?: "")?.value ?: ""
    }

    /** Журнал змін для сторінки статусів. */
    fun log(ctx: Context): org.json.JSONArray = try { org.json.JSONArray(prefs(ctx).getString("log", "[]")) } catch (e: Exception) { org.json.JSONArray() }

    internal fun merge(out: List<LongArray>): List<LongArray> {
        val m = mutableListOf<LongArray>()
        out.sortedBy { it[0] }.forEach { v -> val l = m.lastOrNull(); if (l != null && v[0] <= l[1]) l[1] = maxOf(l[1], v[1]) else m.add(v.copyOf()) }
        return m
    }

    /** Відключення (початок, кінець, мс) з файлу джерела для черги [g]; сусідні й через північ злиті. */
    internal fun parse(json: String, g: String): List<LongArray> {
        val data = JSONObject(json).optJSONObject("fact")?.optJSONObject("data") ?: return emptyList()
        val out = mutableListOf<LongArray>()
        for (k in data.keys()) {
            val day = k.toLongOrNull() ?: continue
            val h = data.optJSONObject(k)?.optJSONObject(g) ?: continue
            val date = Instant.ofEpochSecond(day).atZone(KYIV).toLocalDate()
            for (i in 1..24) {
                val (a, b) = when (h.optString(i.toString())) {
                    "no" -> 0 to 60; "first" -> 0 to 30; "second" -> 30 to 60; else -> continue
                }
                val start = date.atTime(i - 1, a).atZone(KYIV)
                val end = if (i == 24 && b == 60) date.plusDays(1).atStartOfDay(KYIV) else date.atTime(i - 1, 0).atZone(KYIV).plusMinutes(b.toLong())
                val aMs = start.toInstant().toEpochMilli(); val bMs = end.toInstant().toEpochMilli()
                if (bMs > aMs) out.add(longArrayOf(aMs, bMs))
            }
        }
        return merge(out)
    }

    private fun fetchText(targetUrl: String): String {
        val c = URL(targetUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        return try {
            if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Викликається з фонового оновлення і після зміни налаштувань. Мережа – не з головного потоку. */
    fun refresh(ctx: Context, force: Boolean = false) {
        synchronized(lock) {
            val p = prefs(ctx)
            val url = p.getString("url", "") ?: ""
            val g = p.getString("g", "") ?: ""
            if (url.isEmpty() || g.isEmpty() || !allowedUrl(url)) { cancelAll(ctx); return@synchronized }
            var json = p.getString("json", "") ?: ""
            val fmt = p.getString("fmt", "dtek") ?: "dtek"
            val cpu = p.getString("cpu", "") ?: ""
            // перевіряємо зміни графіка раз на 30 хв (фонове оновлення йде кожні 15 хв, тож через раз)
            val every = 29 * 60_000L
            var fresh = false
            if (force || json.isEmpty() || System.currentTimeMillis() - p.getLong("at", 0) > every) {
                try {
                    val reqUrl = if (url == SL_API) url else url + "?t=" + System.currentTimeMillis() / 600_000
                    json = fetchText(reqUrl)
                    p.edit().putString("json", json).putLong("at", System.currentTimeMillis()).apply()
                    fresh = true
                } catch (e: Exception) { /* продовжуємо: нижче може спрацювати запасний Svitlo.live або кеш */ }
            }
            val outagesMut = (if (json.isNotEmpty()) try { if (fmt == "sl") parseSl(json, cpu, g) else parse(json, g) } catch (e: Exception) { emptyList() } else emptyList()).toMutableList()
            val presentMut = (if (json.isNotEmpty()) try { days(json, fmt, g, cpu) } catch (e: Exception) { emptySet() } else emptySet()).toMutableSet()
            var att = if (json.isNotEmpty()) try { attention(json, fmt, cpu) } catch (e: Exception) { "" } else ""

            // запасне джерело Svitlo.live, якщо основне недоступне або в ньому немає сьогодні чи завтра (не частіше разу на 30 хв)
            val today = java.time.LocalDate.now(KYIV).toString()
            val tom = java.time.LocalDate.now(KYIV).plusDays(1).toString()
            if (fmt != "sl" && cpu.isNotEmpty() && (today !in presentMut || tom !in presentMut)) {
                var slJson = p.getString("slJson", "") ?: ""
                var slFresh = false
                if (force || slJson.isEmpty() || System.currentTimeMillis() - p.getLong("slAt", 0) > every) {
                    try {
                        slJson = fetchText(SL_API)
                        p.edit().putString("slJson", slJson).putLong("slAt", System.currentTimeMillis()).apply()
                        slFresh = true
                    } catch (e: Exception) {}
                }
                if (slJson.isNotEmpty()) {
                    val slDays = try { days(slJson, "sl", g, cpu) } catch (e: Exception) { emptySet() }
                    val slOut = try { parseSl(slJson, cpu, g) } catch (e: Exception) { emptyList() }
                    var used = false
                    for (d in listOf(today, tom)) {
                        if (d !in presentMut && d in slDays) {
                            val d0 = java.time.LocalDate.parse(d).atStartOfDay(KYIV).toInstant().toEpochMilli()
                            val d1 = java.time.LocalDate.parse(d).plusDays(1).atStartOfDay(KYIV).toInstant().toEpochMilli()
                            slOut.filter { it[1] > d0 && it[0] < d1 }.forEach { outagesMut.add(longArrayOf(maxOf(it[0], d0), minOf(it[1], d1))) }
                            presentMut.add(d)
                            used = true
                        }
                    }
                    if (used) {
                        if (slFresh) {
                            fresh = true
                            p.edit().putLong("at", System.currentTimeMillis()).apply()
                        }
                        if (att.isEmpty()) att = try { attention(slJson, "sl", cpu) } catch (e: Exception) { "" }
                    }
                }
            }
            if (json.isEmpty() && presentMut.isEmpty()) return@synchronized
            val outages = merge(outagesMut)
            if (fresh) try { trackChanges(ctx, presentMut, outages) } catch (e: Exception) {}
            // для перевірки «мережі немає поза графіком»: відключення, чи є графік на сьогодні, повідомлення оператора
            val arr = org.json.JSONArray(); outages.forEach { arr.put(org.json.JSONArray().put(it[0]).put(it[1])) }
            p.edit().putString("planned", arr.toString())
                .putString("planDays", presentMut.joinToString(","))
                .putString("att", att).apply()
            schedule(ctx, outages)
        }
    }

    /** Після перезавантаження телефона: ставимо будильники заново зі збереженого графіка, без мережі. */
    fun rearm(ctx: Context) {
        synchronized(lock) {
            val p = prefs(ctx)
            val url = p.getString("url", "") ?: ""
            val g = p.getString("g", "") ?: ""
            if (url.isEmpty() || g.isEmpty() || !allowedUrl(url)) return@synchronized
            val arr = try { org.json.JSONArray(p.getString("planned", "[]")) } catch (e: Exception) { return@synchronized }
            val outages = (0 until arr.length()).mapNotNull { arr.optJSONArray(it) }.map { longArrayOf(it.optLong(0), it.optLong(1)) }
            if (outages.isNotEmpty()) { schedule(ctx, outages); return@synchronized }
            val json = p.getString("json", "") ?: ""
            if (json.isEmpty()) return@synchronized
            val fmt = p.getString("fmt", "dtek") ?: "dtek"
            val cpu = p.getString("cpu", "") ?: ""
            val parsed = try { if (fmt == "sl") parseSl(json, cpu, g) else parse(json, g) } catch (e: Exception) { return@synchronized }
            schedule(ctx, parsed)
        }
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

/** Будильники Android зникають після перезавантаження: ставимо їх знову, не чекаючи фонового оновлення. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val done = goAsync()
        Thread {
            try { GpvAlarms.rearm(ctx) } catch (e: Exception) {}
            try { UpdateWorker.now(ctx) } catch (e: Exception) {}
            done.finish()
        }.start()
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
