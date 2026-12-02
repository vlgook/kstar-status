package io.github.vlgook.kstarstatus

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Віджет на головному екрані: мережа є/немає і з якого часу, SoC, запас автономності. */
class StatusWidget : AppWidgetProvider() {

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
        }

        private fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val st = Store(ctx)
            val uk = when (st.lang) { "uk" -> true; "en" -> false; else -> Locale.getDefault().language == "uk" }
            fun t(u: String, e: String) = if (uk) u else e
            val s = st.state
            val v = RemoteViews(ctx.packageName, R.layout.widget_status)

            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.root, open)

            val ink = ctx.getColor(R.color.ink)
            val mute = ctx.getColor(R.color.mute)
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
                st.authError -> { v.setTextViewText(R.id.state, t("Потрібно увійти знову", "Sign in again")); v.setTextColor(R.id.state, ctx.getColor(R.color.warn)) }
                !online -> { v.setTextViewText(R.id.state, t("Немає зв'язку з інвертором", "Inverter offline")); v.setTextColor(R.id.state, mute) }
                island -> { v.setTextViewText(R.id.state, t("Мережі немає", "Grid down")); v.setTextColor(R.id.state, ctx.getColor(R.color.off)) }
                else -> { v.setTextViewText(R.id.state, t("Мережа є", "Grid on")); v.setTextColor(R.id.state, ctx.getColor(R.color.ok)) }
            }

            val since = s.optLong("since", 0)
            v.setTextViewText(R.id.since, when {
                !online && tData > 0 -> t("останні дані ", "last data ") + clock(tData)
                since > 0 -> (if (s.optBoolean("sinceExact", true)) t("з ", "since ") else t("≈ з ", "≈ since ")) + clock(since)
                else -> ""
            })

            val soc = s.optDouble("soc", Double.NaN)
            if (soc.isNaN()) {
                v.setTextViewText(R.id.soc, "–")
                v.setProgressBar(R.id.bar, 100, 0, false)
            } else {
                v.setTextViewText(R.id.soc, "${soc.roundToInt()}%")
                v.setTextColor(R.id.soc, when { soc < 15 -> ctx.getColor(R.color.off); soc < 30 -> ctx.getColor(R.color.warn); else -> ink })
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
                v.setTextViewText(R.id.detail, t("запас при ", "runtime at ") + "${load.roundToInt()} " + t("Вт", "W"))
            } else {
                v.setTextViewText(R.id.runtime, "")
                v.setTextViewText(R.id.detail, if (load > 0) t("навантаження ", "load ") + "${load.roundToInt()} " + t("Вт", "W") else "")
            }

            v.setTextViewText(R.id.upd, if (tData > 0) hm.format(Instant.ofEpochMilli(tData)) else "")
            mgr.updateAppWidget(ids, v)
        }
    }
}
