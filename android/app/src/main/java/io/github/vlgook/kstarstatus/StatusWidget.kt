package io.github.vlgook.kstarstatus

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Віджет на головному екрані: мережа є/немає і з якого часу, SoC, запас автономності. */
class StatusWidget : AppWidgetProvider() {
    private data class Pal(val bg: Int, val ink: Int, val mute: Int, val ok: Int, val off: Int, val warn: Int)


    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        render(ctx, mgr, ids)
        UpdateWorker.schedule(ctx)
        UpdateWorker.now(ctx)
    }

    override fun onEnabled(ctx: Context) {
        UpdateWorker.schedule(ctx)
        UpdateWorker.now(ctx)
    }

    companion object {
        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, StatusWidget::class.java))
            if (ids.isNotEmpty()) render(ctx, mgr, ids)
            val tall = mgr.getAppWidgetIds(ComponentName(ctx, StatusWidgetTall::class.java))
            if (tall.isNotEmpty()) render(ctx, mgr, tall, true)
        }

        /** Смуга графіка відключень на сьогодні: 48 півгодинних клітинок, позначка «зараз», підписи годин. */
        private fun scheduleBitmap(off: BooleanArray, nowFrac: Double, offC: Int, onC: Int, ink: Int, mute: Int): android.graphics.Bitmap {
            val w = 720; val h = 92
            val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            val pt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val sw = w / 48f
            for (i in 0 until 48) {
                pt.color = if (off[i]) offC else onC
                c.drawRoundRect(i * sw + 1.5f, 4f, (i + 1) * sw - 1.5f, 50f, 4f, 4f, pt)
            }
            if (nowFrac in 0.0..1.0) {
                pt.color = ink; val x = (nowFrac * w).toFloat().coerceIn(2f, w - 2f)
                c.drawRect(x - 2.5f, 0f, x + 2.5f, 54f, pt)
            }
            pt.color = mute; pt.textSize = 24f
            listOf(0, 6, 12, 18, 24).forEach { hr ->
                val s = hr.toString(); val tw = pt.measureText(s)
                val x = when (hr) { 0 -> 0f; 24 -> w - tw; else -> hr / 24f * w - tw / 2 }
                c.drawText(s, x, 86f, pt)
            }
            return bmp
        }

        internal fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray, tall: Boolean = false) {
            val st = Store(ctx)
            val uk = when (st.lang) { "uk" -> true; "en" -> false; else -> Locale.getDefault().language == "uk" }
            fun t(u: String, e: String) = if (uk) u else e
            val s = st.state
            val v = RemoteViews(ctx.packageName, if (tall) R.layout.widget_tall else R.layout.widget_status)

            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.root, open)

            // тема, прозорість і акцент з налаштувань
            val cfg = Settings.load(ctx)
            val dark = when (cfg.theme) { "dark" -> true; "light" -> false
                else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES }
            val P = if (dark) Pal(0xFF15181B.toInt(), 0xFFECEEF0.toInt(), 0xFF8B9097.toInt(), 0xFF33C37F.toInt(), 0xFFFF6247.toInt(), 0xFFF2A830.toInt())
                    else Pal(0xFFFFFFFF.toInt(), 0xFF16181A.toInt(), 0xFF696D72.toInt(), 0xFF16884F.toInt(), 0xFFCF3A22.toInt(), 0xFFB57404.toInt())
            val accent = try { Color.parseColor(cfg.accent) } catch (e: Exception) { 0xFF2459D6.toInt() }
            v.setInt(R.id.bg, "setColorFilter", P.bg)
            v.setInt(R.id.bg, "setImageAlpha", (cfg.opacity * 255 / 100).coerceIn(0, 255))
            for (id in intArrayOf(R.id.name, R.id.upd, R.id.since, R.id.detail)) v.setTextColor(id, P.mute)
            v.setTextColor(R.id.runtime, P.ink)
            if (Build.VERSION.SDK_INT >= 31) {
                v.setColorStateList(R.id.bar, "setProgressTintList", ColorStateList.valueOf(accent))
                v.setColorStateList(R.id.bar, "setProgressBackgroundTintList", ColorStateList.valueOf(P.mute))
            }
            val ink = P.ink
            val mute = P.mute
            v.setTextViewText(R.id.name, s.optString("name", "KSTAR").ifEmpty { "KSTAR" })

            if (st.token.isEmpty() || !s.has("cid")) {
                v.setTextViewText(R.id.state, t("Відкрийте застосунок", "Open the app"))
                v.setTextColor(R.id.state, ink)
                v.setTextViewText(R.id.since, t("і увійдіть у KSTAR Sync", "and sign in to KSTAR Sync"))
                v.setTextViewText(R.id.soc, "–")
                v.setTextViewText(R.id.runtime, "")
                v.setTextViewText(R.id.detail, "")
                v.setTextViewText(R.id.upd, "")
                v.setProgressBar(R.id.bar, 100, 0, false)
                if (tall) { v.setTextViewText(R.id.gpvLbl, ""); v.setViewVisibility(R.id.gpvImg, android.view.View.GONE) }
                mgr.updateAppWidget(ids, v)
                return
            }

            val tz = Api.zone(s.optString("tz", "Europe/Kiev"))
            val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(tz)
            val dm = DateTimeFormatter.ofPattern("dd.MM").withZone(tz)
            fun clock(ms: Long): String {
                val i = Instant.ofEpochMilli(ms)
                return if (dm.format(i) == dm.format(Instant.now())) hm.format(i) else dm.format(i) + " " + hm.format(i)
            }

            val tData = s.optLong("tData", 0)
            val online = tData > 0 && System.currentTimeMillis() - tData <= 15 * 60_000L
            val island = s.optBoolean("island")

            when {
                st.authError -> { v.setTextViewText(R.id.state, t("Потрібно увійти знову", "Sign in again")); v.setTextColor(R.id.state, P.warn) }
                !online -> { v.setTextViewText(R.id.state, t("Немає зв'язку з інвертором", "Inverter offline")); v.setTextColor(R.id.state, mute) }
                island -> { v.setTextViewText(R.id.state, t("Мережі немає", "Grid down")); v.setTextColor(R.id.state, P.off) }
                else -> { v.setTextViewText(R.id.state, t("Мережа є", "Grid on")); v.setTextColor(R.id.state, P.ok) }
            }

            val since = s.optLong("since", 0)
            val sinceTxt = when {
                !online && tData > 0 -> t("останні дані ", "last data ") + clock(tData)
                since > 0 -> (if (s.optBoolean("sinceExact", true)) t("з ", "since ") else t("≈ з ", "≈ since ")) + clock(since)
                else -> ""
            }
            // наступна зміна за графіком відключень (якщо вибрано область і чергу)
            val next = if (online) try { GpvAlarms.nextChange(ctx, island, uk) } catch (e: Exception) { null } else null
            v.setTextViewText(R.id.since, listOf(sinceTxt, next ?: "").filter { it.isNotEmpty() }.joinToString(" · "))

            val soc = s.optDouble("soc", Double.NaN)
            if (soc.isNaN()) {
                v.setTextViewText(R.id.soc, "–")
                v.setProgressBar(R.id.bar, 100, 0, false)
            } else {
                v.setTextViewText(R.id.soc, "${soc.roundToInt()}%")
                v.setTextColor(R.id.soc, when { soc < cfg.low2Pct -> P.off; soc < cfg.low1Pct -> P.warn; else -> accent })
                v.setProgressBar(R.id.bar, 100, soc.roundToInt().coerceIn(0, 100), false)
            }

            // запас: до межі розряду з інвертора при поточному навантаженні (як на сторінці статусів)
            val load = s.optDouble("load", 0.0)
            val floor = s.optDouble("floor", 10.0)
            val cap = s.optDouble("cap", 0.0)
            if (!soc.isNaN() && cap > 0 && load > 20) {
                val h = max(0.0, soc - floor) / 100 * cap * 1000 / load
                val txt = when {
                    h >= 48 -> "${(h / 24).roundToInt()} " + t("дн", "d")
                    h >= 10 -> "${h.roundToInt()} " + t("год", "h")
                    else -> { val m = (h * 60).roundToInt(); if (m >= 60) "${m / 60} " + t("год", "h") + " ${m % 60} " + t("хв", "min") else "$m " + t("хв", "min") }
                }
                v.setTextViewText(R.id.runtime, "≈ $txt")
                v.setTextViewText(R.id.detail, t("при ", "at ") + "${load.roundToInt()} " + t("Вт · сер. 10 хв", "W · 10-min avg"))
            } else {
                v.setTextViewText(R.id.runtime, "")
                v.setTextViewText(R.id.detail, if (load > 0) t("навантаження ", "load ") + "${load.roundToInt()} " + t("Вт", "W") else "")
            }

            v.setTextViewText(R.id.upd, if (tData > 0) hm.format(Instant.ofEpochMilli(tData)) else "")

            if (tall) {
                v.setTextColor(R.id.gpvLbl, P.mute)
                val day = try { GpvAlarms.todaySlots(ctx) } catch (e: Exception) { null }
                if (day == null) {
                    v.setTextViewText(R.id.gpvLbl, t("Графік відключень: виберіть область і чергу в застосунку", "Outage schedule: choose region and queue in the app"))
                    v.setViewVisibility(R.id.gpvImg, android.view.View.GONE)
                } else {
                    val (off, frac) = day
                    val n = off.count { it }
                    v.setTextViewText(R.id.gpvLbl, t("Графік на сьогодні · ", "Today’s schedule · ") +
                        (if (n == 0) t("без відключень", "no outages") else t("без світла ", "off ") + "${n / 2} " + t("год", "h") + (if (n % 2 == 1) " 30 " + t("хв", "min") else "")))
                    v.setViewVisibility(R.id.gpvImg, android.view.View.VISIBLE)
                    v.setImageViewBitmap(R.id.gpvImg, scheduleBitmap(off, frac, P.off, (P.ok and 0x00FFFFFF) or 0x66000000, ink, mute))
                }
            }
            mgr.updateAppWidget(ids, v)
        }
    }
}
