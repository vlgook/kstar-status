package io.github.vlgook.kstarstatus

import android.content.Context
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Передає годиннику (Wear OS, окремий APK KSTAR-Status-Wear) готові дані для плитки.
 * Годинник сам в інтернет не ходить: телефон шле зведення щоразу, коли оновлює віджети.
 * Data Layer надсилає елемент лише тоді, коли він змінився, тож зайвих передач немає.
 */
object WearSync {
    const val PATH = "/kstar/status"

    fun push(ctx: Context) {
        try {
            val j = build(ctx) ?: return
            val req = PutDataMapRequest.create(PATH).apply { dataMap.putString("j", j.toString()) }
                .asPutDataRequest().setUrgent()
            Wearable.getDataClient(ctx).putDataItem(req)
        } catch (e: Throwable) {
            // немає Google Play Services чи годинника – нічого страшного
        }
    }

    private fun build(ctx: Context): JSONObject? {
        val st = Store(ctx)
        val s = st.state
        val uk = when (st.lang) { "uk" -> true; "en" -> false; else -> Locale.getDefault().language == "uk" }
        fun t(u: String, e: String) = if (uk) u else e
        val o = JSONObject().put("uk", uk)
        if (st.token.isEmpty() || !s.has("cid")) return o.put("state", "login")
        val tData = s.optLong("tData", 0)
        val online = tData > 0 && System.currentTimeMillis() - tData <= 15 * 60_000L
        val island = s.optBoolean("island")
        o.put("state", when { st.authError -> "auth"; !online -> "offline"; island -> "off"; else -> "on" })
        o.put("tData", tData)
        o.put("since", s.optLong("since", 0)).put("sinceExact", s.optBoolean("sinceExact", true))
        val soc = s.optDouble("soc", Double.NaN)
        if (!soc.isNaN()) o.put("soc", soc.roundToInt())
        val load = s.optDouble("load", 0.0)
        val batt = s.optDouble("batt", 0.0)
        o.put("load", load.roundToInt()).put("batt", (-batt).roundToInt()) // на годиннику: + заряд, − розряд
        val cfg = Settings.load(ctx)
        o.put("low1", cfg.low1Pct).put("low2", cfg.low2Pct)
        // підпис у кільці: запас без мережі / заряд / заряджено
        val floor = s.optDouble("floor", 10.0)
        val cap = s.optDouble("cap", 0.0)
        val sub = when {
            soc.isNaN() -> ""
            island && cap > 0 && load > 20 -> {
                val h = max(0.0, soc - floor) / 100 * cap * 1000 / load
                "≈ " + when {
                    h >= 48 -> "${(h / 24).roundToInt()} " + t("дн", "d")
                    h >= 10 -> "${h.roundToInt()} " + t("год", "h")
                    else -> { val m = (h * 60).roundToInt(); if (m >= 60) "${m / 60} " + t("год", "h") + " ${m % 60} " + t("хв", "min") else "$m " + t("хв", "min") }
                }
            }
            batt < -30 -> t("заряд", "charging")
            soc >= 95 -> t("заряджено", "charged")
            batt > 30 || island -> t("розряд", "discharging")
            else -> t("очікування", "idle")
        }
        o.put("sub", sub)
        // графік відключень: «Світло є до 10:00 · далі без світла до 17:00» і смужка на сьогодні
        if (online) {
            val span = try { GpvAlarms.spanFor(ctx, uk, island) } catch (e: Exception) { null }
            if (span != null) o.put("span", span)
            val day = try { GpvAlarms.todaySlots(ctx) } catch (e: Exception) { null }
            if (day != null) {
                o.put("slots", day.first.joinToString("") { if (it) "1" else "0" })
                o.put("day", LocalDate.now(GpvAlarms.KYIV).toString())
            }
        }
        o.put("queue", try { GpvAlarms.queue(ctx) } catch (e: Exception) { "" })
        return o
    }
}
