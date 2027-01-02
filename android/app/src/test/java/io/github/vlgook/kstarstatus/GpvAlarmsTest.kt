package io.github.vlgook.kstarstatus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class GpvAlarmsTest {

    private val kyiv = GpvAlarms.KYIV
    private val hm = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(kyiv)

    @Test
    fun allowedUrlValidatesSourcesStrictly() {
        assertTrue(GpvAlarms.allowedUrl(""))
        assertTrue(GpvAlarms.allowedUrl("https://dtek-api.svitlo-proxy.workers.dev/"))
        assertTrue(GpvAlarms.allowedUrl("https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/kyiv.json"))
        assertTrue(GpvAlarms.allowedUrl("https://raw.githubusercontent.com/yaroslav2901/OE_OUTAGE_DATA/main/data/Lvivoblenerho.json"))

        assertFalse(GpvAlarms.allowedUrl("https://evil.example.com/kyiv.json"))
        assertFalse(GpvAlarms.allowedUrl("https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/../secret.json"))
        assertFalse(GpvAlarms.allowedUrl("https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/kyiv.json?x=1"))
        assertFalse(GpvAlarms.allowedUrl("https://dtek-api.svitlo-proxy.workers.dev/extra"))
    }

    @Test
    fun mergeCombinesTouchingAndOverlappingIntervals() {
        val merged = GpvAlarms.merge(listOf(
            longArrayOf(300L, 400L),
            longArrayOf(100L, 200L),
            longArrayOf(200L, 250L),
            longArrayOf(220L, 280L),
        ))
        assertEquals(2, merged.size)
        assertEquals(100L, merged[0][0])
        assertEquals(280L, merged[0][1])
        assertEquals(300L, merged[1][0])
        assertEquals(400L, merged[1][1])
    }

    @Test
    fun parseDtekHandlesNormalAndDstDays() {
        val springSec = LocalDate.of(2026, 3, 29).atStartOfDay(kyiv).toEpochSecond()
        val fallSec = LocalDate.of(2026, 10, 25).atStartOfDay(kyiv).toEpochSecond()
        val json = """
            {
              "fact": {
                "data": {
                  "$springSec": {
                    "GPV1.1": { "11": "second", "12": "no", "24": "no" }
                  },
                  "$fallSec": {
                    "GPV1.1": { "11": "no", "12": "first" }
                  }
                }
              }
            }
        """.trimIndent()

        val outages = GpvAlarms.parse(json, "GPV1.1")
        assertEquals(3, outages.size)

        // Spring-forward day (23h): wall-clock 10:30–12:00 and 23:00–24:00 (next day 00:00)
        assertEquals("2026-03-29 10:30", hm.format(Instant.ofEpochMilli(outages[0][0])))
        assertEquals("2026-03-29 12:00", hm.format(Instant.ofEpochMilli(outages[0][1])))
        assertEquals("2026-03-29 23:00", hm.format(Instant.ofEpochMilli(outages[1][0])))
        assertEquals("2026-03-30 00:00", hm.format(Instant.ofEpochMilli(outages[1][1])))

        // Fall-back day (25h): wall-clock 10:00–11:30
        assertEquals("2026-10-25 10:00", hm.format(Instant.ofEpochMilli(outages[2][0])))
        assertEquals("2026-10-25 11:30", hm.format(Instant.ofEpochMilli(outages[2][1])))

        assertEquals("10:30–12:00, 23:00–24:00", GpvAlarms.dayText("2026-03-29", outages))
        assertEquals("10:00–11:30", GpvAlarms.dayText("2026-10-25", outages))
        assertEquals(setOf("2026-03-29", "2026-10-25"), GpvAlarms.days(json, "dtek", "GPV1.1", ""))
    }

    @Test
    fun parseSlSkipsMalformedKeysAndHandlesStringifiedBody() {
        val inner = """
            {
              "regions": [
                {
                  "cpu": "kyiv",
                  "schedule": {
                    "4.1": {
                      "2026-03-29": {
                        "bad": 2,
                        "25:00": 2,
                        "14:00": 2,
                        "14:30": 2,
                        "15:00": 1,
                        "23:30": 2
                      },
                      "2026-03-30": {
                        "00:00": 2
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val wrapped = org.json.JSONObject().put("body", inner).toString()

        val outages = GpvAlarms.parseSl(wrapped, "kyiv", "GPV4.1")
        assertEquals(2, outages.size)
        assertEquals("2026-03-29 14:00", hm.format(Instant.ofEpochMilli(outages[0][0])))
        assertEquals("2026-03-29 15:00", hm.format(Instant.ofEpochMilli(outages[0][1])))
        // 23:30 on Mar 29 merges seamlessly with 00:00 on Mar 30
        assertEquals("2026-03-29 23:30", hm.format(Instant.ofEpochMilli(outages[1][0])))
        assertEquals("2026-03-30 00:30", hm.format(Instant.ofEpochMilli(outages[1][1])))

        assertEquals(setOf("2026-03-29", "2026-03-30"), GpvAlarms.days(wrapped, "sl", "GPV4.1", "kyiv"))
    }
}
