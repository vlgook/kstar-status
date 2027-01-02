package io.github.vlgook.kstarstatus

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class SettingsAndApiTest {

    @Test
    fun settingsFromJsonClampsAndValidates() {
        val raw = JSONObject()
            .put("theme", "invalid")
            .put("opacity", 5)
            .put("accent", "javascript:alert(1)")
            .put("offMin", 999)
            .put("low1Pct", 1)
            .put("low2Pct", 99)
            .put("fullPct", 10)
            .put("quiet", true)
            .put("quietFrom", "bad")
            .put("quietTo", "06:30")
            .put("schedLead", 1)

        val s = Settings.fromJson(raw)
        assertEquals("system", s.theme)
        assertEquals(30, s.opacity)
        assertEquals("#2459d6", s.accent)
        assertEquals(240, s.offMin)
        assertEquals(5, s.low1Pct)
        assertEquals(90, s.low2Pct)
        assertEquals(50, s.fullPct)
        assertEquals("23:00", s.quietFrom)
        assertEquals("06:30", s.quietTo)
        assertEquals(5, s.schedLead)
    }

    @Test
    fun settingsRoundTripPreservesValidValues() {
        val orig = Settings(
            theme = "dark",
            opacity = 80,
            accent = "#1a2b3c",
            off = false,
            offMin = 12,
            quiet = true,
            quietFrom = "22:30",
            quietTo = "07:15",
            schedLead = 45,
        )
        assertEquals(orig, Settings.fromJson(orig.toJson()))
    }

    @Test
    fun isQuietAtHandlesDaytimeAndOvernightWindows() {
        val overnight = Settings(quiet = true, quietFrom = "23:00", quietTo = "07:00")
        assertTrue(overnight.isQuietAt(23 * 60))
        assertTrue(overnight.isQuietAt(2 * 60))
        assertFalse(overnight.isQuietAt(7 * 60))
        assertFalse(overnight.isQuietAt(12 * 60))

        val daytime = Settings(quiet = true, quietFrom = "13:00", quietTo = "15:00")
        assertFalse(daytime.isQuietAt(12 * 60 + 59))
        assertTrue(daytime.isQuietAt(13 * 60))
        assertTrue(daytime.isQuietAt(14 * 60 + 30))
        assertFalse(daytime.isQuietAt(15 * 60))

        val disabled = Settings(quiet = false, quietFrom = "00:00", quietTo = "23:59")
        assertFalse(disabled.isQuietAt(12 * 60))
    }

    @Test
    fun apiZoneAndParseTimeHandleValidAndInvalidInputs() {
        assertEquals(ZoneId.of("Europe/Kyiv"), Api.zone("Europe/Kyiv"))
        assertEquals(ZoneId.of("UTC+2"), Api.zone("UTC+2"))
        assertEquals(ZoneId.of("Europe/Kiev"), Api.zone("Not/A_Zone"))

        val t1 = Api.parseTime("2026-06-15 12:30:45", "UTC+3")
        val t2 = Api.parseTime("2026-06-15+12:30", "UTC+3")
        assertEquals(45_000L, t1 - t2)
        assertEquals(0L, Api.parseTime("invalid-date", "UTC+3"))
    }
}
