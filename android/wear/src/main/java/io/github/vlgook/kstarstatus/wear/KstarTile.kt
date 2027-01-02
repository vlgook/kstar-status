package io.github.vlgook.kstarstatus.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.degrees
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Arc
import androidx.wear.protolayout.LayoutElementBuilders.ArcLine
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Image
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Spannable
import androidx.wear.protolayout.LayoutElementBuilders.SpanText
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.EventBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Плитка KSTAR Статус: стан мережі, кільце заряду, потужність, наступна зміна за графіком і смужка графіка на сьогодні.
 * Розміри задані для екрана 233 dp (OnePlus Watch 4) і масштабуються під інші годинники.
 */
class KstarTile : TileService() {

    private companion object {
        const val RES_VER = "1"
        const val BOLT = "bolt"
        val KYIV: ZoneId = try { ZoneId.of("Europe/Kyiv") } catch (e: Exception) { ZoneId.of("Europe/Kiev") }

        // темна палітра сторінки статусів
        const val INK = 0xFFECEEF2.toInt()
        const val MUTE = 0xFF9AA1AD.toInt()
        const val DIM = 0xFF6B7280.toInt()
        const val TRACK = 0xFF252A33.toInt()
        const val ACCENT = 0xFF6A96FF.toInt()
        const val WARN = 0xFFF2A830.toInt()
        const val OFF = 0xFFFF6247.toInt()
        const val OK_BG = 0xFF12301F.toInt()
        const val OK_INK = 0xFF7FF0B4.toInt()
        const val OFF_BG = 0xFF3A1712.toInt()
        const val OFF_INK = 0xFFFFB3A5.toInt()
        const val BAR_ON = 0xFF1F4D33.toInt()
        const val BAR_OFF = 0xFFA8321F.toInt()
    }

    @Suppress("DEPRECATION")
    override fun onTileEnterEvent(requestParams: EventBuilders.TileEnterEvent) {
        super.onTileEnterEvent(requestParams)
        // при переході на плитку одразу перевіряємо Data Layer (на випадок затриманого фонового DataService)
        Data.fetch(this)
    }

    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val w = req.deviceConfiguration.screenWidthDp.takeIf { it > 0 } ?: 233
        val j = Data.load(this)
        if (j == null || System.currentTimeMillis() - Data.lastSync(this) > 30_000L) Data.fetch(this)
        val root = try { layout(j, w / 233f) } catch (e: Exception) { message("KSTAR", e.javaClass.simpleName, w / 233f) }
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RES_VER)
            // тривалість «з 07:11 · 1 год 17 хв» і риска «зараз» на смужці – перераховуються раз на 5 хвилин
            .setFreshnessIntervalMillis(5 * 60_000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
            .build()
        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(
            ResourceBuilders.Resources.Builder()
                .setVersion(RES_VER)
                .addIdToImageMapping(BOLT, ResourceBuilders.ImageResource.Builder()
                    .setAndroidResourceByResId(ResourceBuilders.AndroidImageResourceByResId.Builder()
                        .setResourceId(R.drawable.ic_bolt_line).build())
                    .build())
                .build())

    // ---------- розмітка ----------

    private fun layout(j: JSONObject?, k: Float): LayoutElement {
        val uk = j?.optBoolean("uk", Locale.getDefault().language == "uk") ?: (Locale.getDefault().language == "uk")
        fun t(u: String, e: String) = if (uk) u else e
        if (j == null) return message(t("KSTAR Статус", "KSTAR Status"), t("Чекаю дані з телефона…", "Waiting for the phone…"), k)
        when (j.optString("state")) {
            "login" -> return message(t("Відкрийте застосунок", "Open the app"), t("на телефоні й увійдіть у KSTAR Sync", "on the phone and sign in to KSTAR Sync"), k)
            "auth" -> return message(t("Потрібно увійти знову", "Sign in again"), t("у застосунку на телефоні", "in the phone app"), k)
        }

        val now = System.currentTimeMillis()
        val tData = j.optLong("tData", 0)
        val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(KYIV)
        val dm = DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(KYIV)
        fun clock(ms: Long): String {
            val d = Instant.ofEpochMilli(ms).atZone(KYIV).toLocalDate()
            return (if (d == LocalDate.now(KYIV)) hm else dm).format(Instant.ofEpochMilli(ms))
        }
        // телефон давно не надсилав свіжих даних – показуємо як «немає зв'язку»
        val stale = tData <= 0 || now - tData > 20 * 60_000L
        val state = if (stale) "offline" else j.optString("state")
        val island = state == "off"

        val (title, bg, fg) = when (state) {
            "on" -> Triple(t("Мережа є", "Grid on"), OK_BG, OK_INK)
            "off" -> Triple(t("Мережі немає", "Grid down"), OFF_BG, OFF_INK)
            else -> Triple(t("Немає зв'язку", "No connection"), TRACK, INK)
        }
        val since = j.optLong("since", 0)
        val sinceTxt = when {
            state == "offline" -> if (tData > 0) t("останні дані ", "last data ") + clock(tData) else ""
            since > 0 -> (if (j.optBoolean("sinceExact", true)) t("з ", "since ") else t("≈ з ", "≈ since ")) +
                clock(since) + " · " + dur(now - since, uk)
            else -> ""
        }

        val col = Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        // плашка стану мережі
        col.addContent(Box.Builder()
            .setModifiers(ModifiersBuilders.Modifiers.Builder()
                .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(bg))
                    .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(12 * k)).build()).build())
                .setPadding(ModifiersBuilders.Padding.Builder().setStart(dp(10 * k)).setEnd(dp(11 * k))
                    .setTop(dp(4 * k)).setBottom(dp(4 * k)).build())
                .build())
            .addContent(Row.Builder().setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .addContent(Image.Builder().setResourceId(BOLT).setWidth(dp(12 * k)).setHeight(dp(12 * k))
                    .setColorFilter(LayoutElementBuilders.ColorFilter.Builder().setTint(argb(fg)).build()).build())
                .addContent(Spacer.Builder().setWidth(dp(5 * k)).build())
                .addContent(text(title, 13 * k, fg, bold = true))
                .build())
            .build())
        if (sinceTxt.isNotEmpty()) {
            col.addContent(Spacer.Builder().setHeight(dp(3 * k)).build())
            col.addContent(text(sinceTxt, 10.5f * k, MUTE))
        }
        col.addContent(Spacer.Builder().setHeight(dp(7 * k)).build())

        // кільце заряду + потужність
        val soc = if (j.has("soc")) j.optInt("soc") else -1
        val low1 = j.optInt("low1", 30); val low2 = j.optInt("low2", 15)
        val ringC = when {
            soc < 0 -> MUTE
            soc < low2 -> OFF
            island || soc < low1 -> WARN
            else -> ACCENT
        }
        val ringD = 64 * k
        val ring = Box.Builder().setWidth(dp(ringD)).setHeight(dp(ringD))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(arc(359.9f, TRACK, 6.5f * k))
        if (soc > 0) ring.addContent(arc(3.6f * soc.coerceAtMost(100) - 0.1f, ringC, 6.5f * k))
        ring.addContent(Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(Spannable.Builder()
                .addSpan(span(if (soc >= 0) "$soc" else "–", 18 * k, INK, true))
                .addSpan(span(if (soc >= 0) "%" else "", 10 * k, INK, true))
                .build())
            .addContent(text(j.optString("sub"), 8.5f * k, MUTE))
            .build())

        val load = j.optInt("load"); val batt = j.optInt("batt")
        val w = t("Вт", "W")
        val power = Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
            .addContent(text(t("Дім", "Home"), 9 * k, MUTE))
            .addContent(text("$load $w", 13 * k, INK, bold = true))
            .addContent(Spacer.Builder().setHeight(dp(3 * k)).build())
            .addContent(text(t("Батарея", "Battery"), 9 * k, MUTE))
            .addContent(text((if (batt > 0) "+" else if (batt < 0) "−" else "") + "${kotlin.math.abs(batt)} $w", 13 * k, INK, bold = true))
            .build()
        col.addContent(Row.Builder().setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(ring.build())
            .addContent(Spacer.Builder().setWidth(dp(11 * k)).build())
            .addContent(power)
            .build())

        // наступна зміна за графіком: «Світло є до 10:00» / «далі без світла до 17:00»
        val spanTxt = if (state == "offline") "" else j.optString("span")
        if (spanTxt.isNotEmpty()) {
            val parts = spanTxt.split(" · ", limit = 2)
            col.addContent(Spacer.Builder().setHeight(dp(7 * k)).build())
            col.addContent(timeBold(parts[0], 11.5f * k, INK))
            if (parts.size > 1) col.addContent(text(parts[1], 10 * k, MUTE))
        }

        // смужка графіка на сьогодні (0–24) з рискою «зараз»
        val slots = j.optString("slots")
        if (state != "offline" && slots.length == 48 && j.optString("day") == LocalDate.now(KYIV).toString()) {
            col.addContent(Spacer.Builder().setHeight(dp(6 * k)).build())
            col.addContent(scheduleBar(slots, 126 * k, k))
            col.addContent(Spacer.Builder().setHeight(dp(2 * k)).build())
            col.addContent(ticks(126 * k, k))
        }

        // черга і час останніх даних інвертора
        val foot = listOf(j.optString("queue").let { if (it.isEmpty()) "" else t("черга ", "queue ") + it },
            if (tData > 0) hm.format(Instant.ofEpochMilli(tData)) else "").filter { it.isNotEmpty() }.joinToString(" · ")
        if (foot.isNotEmpty()) {
            col.addContent(Spacer.Builder().setHeight(dp(6 * k)).build())
            col.addContent(text(foot, 8.5f * k, if (stale) WARN else DIM))
        }

        return Box.Builder().setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(clickOpen())
            .addContent(col.build())
            .build()
    }

    /** Дотик до плитки відкриває застосунок на телефоні (через OpenActivity на годиннику). */
    private fun clickOpen() = ModifiersBuilders.Modifiers.Builder()
        .setClickable(ModifiersBuilders.Clickable.Builder().setId("open")
            .setOnClick(ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(OpenActivity::class.java.name)
                    .addKeyToExtraMapping("open", ActionBuilders.AndroidBooleanExtra.Builder().setValue(true).build())
                    .build())
                .build())
            .build())
        .build()

    private fun message(title: String, sub: String, k: Float): LayoutElement =
        Box.Builder().setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(clickOpen())
            .addContent(Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .addContent(Image.Builder().setResourceId(BOLT).setWidth(dp(22 * k)).setHeight(dp(22 * k))
                    .setColorFilter(LayoutElementBuilders.ColorFilter.Builder().setTint(argb(ACCENT)).build()).build())
                .addContent(Spacer.Builder().setHeight(dp(6 * k)).build())
                .addContent(text(title, 14 * k, INK, bold = true, lines = 2))
                .addContent(Spacer.Builder().setHeight(dp(3 * k)).build())
                .addContent(Box.Builder().setWidth(dp(160 * k)).addContent(text(sub, 11 * k, MUTE, lines = 3)).build())
                .build())
            .build()

    // ---------- дрібні будівельні блоки ----------

    private fun style(size: Float, color: Int, bold: Boolean) = FontStyle.Builder()
        .setSize(sp(size))
        .setColor(argb(color))
        .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL)
        .build()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 1): LayoutElement =
        Text.Builder().setText(s).setFontStyle(style(size, color, bold)).setMaxLines(lines)
            .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER).build()

    private fun span(s: String, size: Float, color: Int, bold: Boolean) =
        SpanText.Builder().setText(s).setFontStyle(style(size, color, bold)).build()

    /** Час у рядку виділяємо жирним: «Світло є до **10:00**». */
    private fun timeBold(s: String, size: Float, color: Int): LayoutElement {
        val m = Regex("\\d{1,2}:\\d{2}").find(s) ?: return text(s, size, color)
        val b = Spannable.Builder().setMaxLines(2).setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
        if (m.range.first > 0) b.addSpan(span(s.substring(0, m.range.first), size, color, false))
        b.addSpan(span(m.value, size, color, true))
        if (m.range.last + 1 < s.length) b.addSpan(span(s.substring(m.range.last + 1), size, color, false))
        return b.build()
    }

    private fun arc(deg: Float, color: Int, thick: Float): LayoutElement =
        Arc.Builder().setAnchorAngle(degrees(0f)).setAnchorType(LayoutElementBuilders.ARC_ANCHOR_START)
            .addContent(ArcLine.Builder().setLength(degrees(deg)).setThickness(dp(thick)).setColor(argb(color)).build())
            .build()

    private fun scheduleBar(slots: String, wDp: Float, k: Float): LayoutElement {
        val h = 6 * k
        val row = Row.Builder()
        var i = 0
        while (i < 48) {
            var e = i
            while (e < 48 && slots[e] == slots[i]) e++
            row.addContent(Box.Builder().setWidth(dp(wDp * (e - i) / 48f)).setHeight(dp(h))
                .setModifiers(ModifiersBuilders.Modifiers.Builder()
                    .setBackground(ModifiersBuilders.Background.Builder()
                        .setColor(argb(if (slots[i] == '1') BAR_OFF else BAR_ON)).build()).build())
                .build())
            i = e
        }
        val nowZ = java.time.ZonedDateTime.now(KYIV)
        val frac = ((nowZ.hour * 60 + nowZ.minute) / 1440f).coerceIn(0f, 1f)
        val mark = Box.Builder().setWidth(dp(wDp)).setHeight(dp(h + 6 * k))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(ModifiersBuilders.Modifiers.Builder()
                .setPadding(ModifiersBuilders.Padding.Builder().setStart(dp((wDp * frac - k).coerceAtLeast(0f))).build()).build())
            .addContent(Box.Builder().setWidth(dp(2 * k)).setHeight(dp(h + 6 * k))
                .setModifiers(ModifiersBuilders.Modifiers.Builder()
                    .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(0xFFFFFFFF.toInt()))
                        .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(k)).build()).build()).build())
                .build())
            .build()
        return Box.Builder().setWidth(dp(wDp)).setHeight(dp(h + 6 * k))
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(Box.Builder().setWidth(dp(wDp)).setHeight(dp(h))
                .setModifiers(ModifiersBuilders.Modifiers.Builder()
                    .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(BAR_ON))
                        .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(h / 2)).build()).build()).build())
                .addContent(row.build())
                .build())
            .addContent(mark)
            .build()
    }

    private fun ticks(wDp: Float, k: Float): LayoutElement {
        val r = Row.Builder()
        val labels = listOf("0", "6", "12", "18", "24")
        val cell = wDp / 4f
        labels.forEachIndexed { i, s ->
            val wCell = if (i == 0 || i == labels.size - 1) cell / 2 else cell
            r.addContent(Box.Builder().setWidth(dp(wCell))
                .setHorizontalAlignment(when (i) { 0 -> LayoutElementBuilders.HORIZONTAL_ALIGN_START
                    labels.size - 1 -> LayoutElementBuilders.HORIZONTAL_ALIGN_END
                    else -> LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER })
                .addContent(text(s, 7.5f * k, DIM)).build())
        }
        return r.build()
    }

    private fun dur(ms: Long, uk: Boolean): String {
        val m = (ms / 60_000L).coerceAtLeast(0)
        val d = m / 1440; val h = (m % 1440) / 60; val mm = m % 60
        val (dd, hh, mi) = if (uk) Triple("д", "год", "хв") else Triple("d", "h", "min")
        return when {
            d > 0 -> "$d $dd $h $hh"
            h > 0 -> "$h $hh $mm $mi"
            else -> "$mm $mi"
        }
    }
}
