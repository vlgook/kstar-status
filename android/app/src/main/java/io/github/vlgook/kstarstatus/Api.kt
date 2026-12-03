package io.github.vlgook.kstarstatus

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Мінімальний клієнт API порталу KSTAR Sync – ті самі запити, що робить сторінка статусів. */
class Api(private val token: String) {
    class AuthException : Exception("AUTH")

    private val base = "https://sync.ksdatacloud.com/api"

    private fun get(path: String): Any? {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Accept-Language", "en")
        c.setRequestProperty("Accept", "application/json")
        try {
            val code = c.responseCode
            if (code == 401) throw AuthException()
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("HTTP $code")
            val j = JSONObject(body)
            if (j.optInt("code") == 401) throw AuthException()
            if (j.optInt("code") != 200) throw Exception("API ${j.optInt("code")} ${j.optString("msg")}")
            return j.opt("data")
        } finally {
            c.disconnect()
        }
    }

    /** Поточний час станції у форматі, який вимагає портал (stime). */
    private fun stime(tz: String): String =
        ZonedDateTime.now(zone(tz)).format(DateTimeFormatter.ofPattern("yyyy-MM-dd+HH:mm:ss"))

    data class Live(
        val soc: Double, val load: Double, val batt: Double,
        val island: Boolean, val tData: Long
    )

    fun live(cid: String, tz: String): Live {
        val logic = get("/residential/device/detail/logic?collectId=$cid&refreshFlag=false") as? JSONObject ?: JSONObject()
        val nav = get("/residential/device/detail/navigation/data?collectId=$cid") as? JSONObject ?: JSONObject()
        val ver = get("/residential/device/detail/overview/version?deviceId=$cid&stime=${stime(tz)}") as? JSONObject ?: JSONObject()
        val sys = ver.optString("System Status") + " " + ver.optString("INV Status")
        val tData = parseTime(nav.optString("saveTime"), tz)
        val now = logic.optString("load_power").toDoubleOrNull() ?: 0.0
        return Live(
            soc = logic.optString("battery_soc").toDoubleOrNull() ?: Double.NaN,
            load = avgLoad(cid, tz, tData, now),
            batt = logic.optString("battery_power").toDoubleOrNull() ?: 0.0,
            island = Regex("island|off.?grid", RegexOption.IGNORE_CASE).containsMatchIn(sys),
            tData = tData
        )
    }

    /** Середнє навантаження за останні 10 хв: поточне значення + 5-хвилинні записи історії (як на сторінці статусів). */
    private fun avgLoad(cid: String, tz: String, tData: Long, now: Double): Double {
        if (tData <= 0) return now
        return try {
            val day = java.time.Instant.ofEpochMilli(tData).atZone(zone(tz)).toLocalDate().toString()
            val h = get("/residential/history/data/kse/list?deviceId=$cid&stime=$day") as? JSONObject ?: return now
            val title = h.optJSONArray("title") ?: return now
            val rows = h.optJSONArray("dataList") ?: return now
            val names = (0 until title.length()).map { title.optString(it) }
            fun sum(r: org.json.JSONArray, f: String) = listOf("R", "S", "T").sumOf { p ->
                val i = names.indexOf("$p-phase $f"); if (i >= 0) r.optString(i).toDoubleOrNull() ?: 0.0 else 0.0 }
            val vals = mutableListOf(now)
            for (k in 0 until rows.length()) {
                val r = rows.optJSONArray(k) ?: continue
                val tr = parseTime(r.optString(0), tz)
                if (tr > tData - 630_000L && tr < tData - 60_000L) vals.add(maxOf(0.0, sum(r, "Inverter Power") - sum(r, "Grid Meter Power")))
            }
            vals.average()
        } catch (e: AuthException) { throw e } catch (e: Exception) { now }
    }

    companion object {
        fun zone(tz: String): ZoneId = try { ZoneId.of(tz) } catch (e: Exception) { ZoneId.of("Europe/Kiev") }

        fun parseTime(s: String, tz: String): Long {
            val m = Regex("(\\d{4}-\\d\\d-\\d\\d)[ T+](\\d\\d:\\d\\d(?::\\d\\d)?)").find(s) ?: return 0L
            val t = m.groupValues[2].let { if (it.length == 5) "$it:00" else it }
            return try {
                LocalDateTime.parse(m.groupValues[1] + "T" + t).atZone(zone(tz)).toInstant().toEpochMilli()
            } catch (e: Exception) { 0L }
        }
    }
}
