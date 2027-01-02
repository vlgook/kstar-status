package io.github.vlgook.kstarstatus

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifierAndUpdaterTest {

    @Test
    fun notifierDurationAndSocFormatting() {
        assertEquals("45 хв", Notifier.dur(45, true))
        assertEquals("45 min", Notifier.dur(45, false))
        assertEquals("2 год", Notifier.dur(120, true))
        assertEquals("2 h 15 min", Notifier.dur(135, false))

        assertEquals(" · батарея 84%", Notifier.soc(JSONObject().put("soc", 83.6), true))
        assertEquals(" · battery 84%", Notifier.soc(JSONObject().put("soc", 83.6), false))
        assertEquals("", Notifier.soc(JSONObject(), true))
    }

    @Test
    fun notifierRuntimeAndOutlook() {
        val islandState = JSONObject()
            .put("island", true)
            .put("soc", 60.0)
            .put("floor", 10.0)
            .put("cap", 10.0) // 5 kWh usable
            .put("load", 1000.0) // 1 kW -> 5h = 300 min
            .put("typMed", 180) // 3h typical outage

        assertEquals(", запас ≈ 5 год", Notifier.runtime(islandState, true))
        assertEquals(", runtime ≈ 5 h", Notifier.runtime(islandState, false))
        assertEquals("", Notifier.runtime(JSONObject(islandState.toString()).put("island", false), true))

        val now = 1_000_000_000L
        val outlookUk = Notifier.outlook(islandState, now, now, true)
        assertTrue(outlookUk.contains("3 год"))
        assertTrue(outlookUk.contains("вистачить із запасом"))

        val tightState = JSONObject(islandState.toString()).put("load", 2500.0) // 2h runtime vs 3h left
        val outlookEn = Notifier.outlook(tightState, now, now, false)
        assertTrue(outlookEn.contains("may run out"))
    }

    @Test
    fun updaterVersionComparisonAndNotesParsing() {
        assertTrue(Updater.newer("2.8.2", "2.8.1"))
        assertTrue(Updater.newer("2.10.0", "2.9.9"))
        assertTrue(Updater.newer("3.0.0", "2.99.99"))
        assertFalse(Updater.newer("2.8.2", "2.8.2"))
        assertFalse(Updater.newer("2.8.1", "2.8.2"))

        val body = """
            <!--uk-->
            - **Безпека:** екранування `HTML`
            - Виправлено графік
            <!--en-->
            - **Security:** escaped `HTML`
            - Fixed schedule
            <!--end-->
        """.trimIndent()

        assertEquals("• Безпека: екранування HTML\n• Виправлено графік", Updater.notes(body, true))
        assertEquals("• Security: escaped HTML\n• Fixed schedule", Updater.notes(body, false))
    }
}
