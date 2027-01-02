package io.github.vlgook.kstarstatus

import android.content.Context
import org.json.JSONObject

/** Налаштування віджета і сповіщень; змінюються на екрані ⚙ сторінки статусів. */
data class Settings(
    val theme: String = "system",      // system | light | dark
    val opacity: Int = 95,             // непрозорість фону віджета, %
    val accent: String = "#2459d6",
    val off: Boolean = true, val offMin: Int = 5,
    val back: Boolean = true,
    val low1: Boolean = true, val low1Pct: Int = 30,
    val low2: Boolean = true, val low2Pct: Int = 15,
    val full: Boolean = true, val fullPct: Int = 95,
    val quiet: Boolean = false, val quietFrom: String = "23:00", val quietTo: String = "07:00",
    val schedOff: Boolean = true, val schedOn: Boolean = true, val schedLead: Int = 30,
    val schedChg: Boolean = true, val unpl: Boolean = true, val chgWarn: Boolean = true, val weekly: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("theme", theme).put("opacity", opacity).put("accent", accent)
        .put("off", off).put("offMin", offMin).put("back", back)
        .put("low1", low1).put("low1Pct", low1Pct).put("low2", low2).put("low2Pct", low2Pct)
        .put("full", full).put("fullPct", fullPct)
        .put("quiet", quiet).put("quietFrom", quietFrom).put("quietTo", quietTo)
        .put("schedOff", schedOff).put("schedOn", schedOn).put("schedLead", schedLead).put("schedChg", schedChg).put("unpl", unpl).put("chgWarn", chgWarn).put("weekly", weekly)

    /** Чи зараз тихі години (за часом телефона). */
    fun isQuietNow(): Boolean = isQuietAt(java.time.LocalTime.now().let { it.hour * 60 + it.minute })

    internal fun isQuietAt(now: Int): Boolean {
        if (!quiet) return false
        fun m(s: String) = s.split(":").let { (it.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (it.getOrNull(1)?.toIntOrNull() ?: 0) }
        val a = m(quietFrom); val b = m(quietTo)
        return if (a <= b) now in a until b else now >= a || now < b
    }

    companion object {
        private val hex = Regex("^#[0-9a-fA-F]{6}$")
        private val hm = Regex("^\\d{2}:\\d{2}$")

        fun fromJson(j: JSONObject?): Settings {
            val d = Settings()
            if (j == null) return d
            fun i(k: String, def: Int, lo: Int, hi: Int) = j.optInt(k, def).coerceIn(lo, hi)
            return Settings(
                theme = j.optString("theme", d.theme).takeIf { it in setOf("system", "light", "dark") } ?: d.theme,
                opacity = i("opacity", d.opacity, 30, 100),
                accent = j.optString("accent", d.accent).takeIf { hex.matches(it) } ?: d.accent,
                off = j.optBoolean("off", d.off), offMin = i("offMin", d.offMin, 1, 240),
                back = j.optBoolean("back", d.back),
                low1 = j.optBoolean("low1", d.low1), low1Pct = i("low1Pct", d.low1Pct, 5, 90),
                low2 = j.optBoolean("low2", d.low2), low2Pct = i("low2Pct", d.low2Pct, 5, 90),
                full = j.optBoolean("full", d.full), fullPct = i("fullPct", d.fullPct, 50, 100),
                quiet = j.optBoolean("quiet", d.quiet),
                quietFrom = j.optString("quietFrom", d.quietFrom).takeIf { hm.matches(it) } ?: d.quietFrom,
                quietTo = j.optString("quietTo", d.quietTo).takeIf { hm.matches(it) } ?: d.quietTo,
                schedOff = j.optBoolean("schedOff", d.schedOff), schedOn = j.optBoolean("schedOn", d.schedOn),
                schedLead = i("schedLead", d.schedLead, 5, 120),
                schedChg = j.optBoolean("schedChg", d.schedChg),
                unpl = j.optBoolean("unpl", d.unpl),
                chgWarn = j.optBoolean("chgWarn", d.chgWarn),
                weekly = j.optBoolean("weekly", d.weekly),
            )
        }

        fun load(ctx: Context): Settings = try {
            fromJson(JSONObject(ctx.getSharedPreferences("kstar", Context.MODE_PRIVATE).getString("settings", "{}") ?: "{}"))
        } catch (e: Exception) { Settings() }

        fun save(ctx: Context, s: Settings) =
            ctx.getSharedPreferences("kstar", Context.MODE_PRIVATE).edit().putString("settings", s.toJson().toString()).apply()
    }
}
