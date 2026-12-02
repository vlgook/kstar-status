package io.github.vlgook.kstarstatus

import android.content.Context
import org.json.JSONObject

/** Дані для віджета: токен порталу, мова і останній відомий стан станції. */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("kstar", Context.MODE_PRIVATE)

    var token: String
        get() = p.getString("token", "") ?: ""
        set(v) = p.edit().putString("token", v).apply()

    var lang: String
        get() = p.getString("lang", "") ?: ""
        set(v) = p.edit().putString("lang", v).apply()

    /** Стан станції (JSON): sid, cid, name, tz, island, online, tData, soc, load, batt, floor, cap, since, at. */
    var state: JSONObject
        get() = try { JSONObject(p.getString("state", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        set(v) = p.edit().putString("state", v.toString()).apply()

    var authError: Boolean
        get() = p.getBoolean("authError", false)
        set(v) = p.edit().putBoolean("authError", v).apply()

    var lastError: String
        get() = p.getString("lastError", "") ?: ""
        set(v) = p.edit().putString("lastError", v).apply()
}
