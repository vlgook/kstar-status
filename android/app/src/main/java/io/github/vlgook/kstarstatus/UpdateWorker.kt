package io.github.vlgook.kstarstatus

import android.content.Context
import kotlin.math.roundToInt
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Фонове оновлення віджета: раз на 15 хв (мінімум, який дозволяє Android) бере дані з порталу. */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try { Updater.checkInBackground(applicationContext) } catch (e: Exception) {}
        try { GpvAlarms.refresh(applicationContext) } catch (e: Exception) {}
        val st = Store(applicationContext)
        val s = st.state
        val cid = s.optString("cid")
        if (st.token.isEmpty() || cid.isEmpty()) {
            StatusWidget.refreshAll(applicationContext)
            return@withContext Result.success()
        }
        try {
            val tz = s.optString("tz", "Europe/Kiev")
            val l = Api(st.token).live(cid, tz)
            val prevIsland = if (s.has("island")) s.optBoolean("island") else null
            if (!l.soc.isNaN()) s.put("soc", l.soc)
            s.put("load", l.load)
            s.put("batt", l.batt)
            s.put("island", l.island)
            if (l.tData > 0) s.put("tData", l.tData)
            s.put("online", l.tData > 0 && System.currentTimeMillis() - l.tData <= 15 * 60_000L)
            // стан мережі змінився між оновленнями: точного моменту не знаємо, позначаємо приблизно
            if (prevIsland != null && prevIsland != l.island) {
                s.put("since", l.tData.takeIf { it > 0 } ?: System.currentTimeMillis())
                s.put("sinceExact", false)
            }
            s.put("at", System.currentTimeMillis())
            // під час відключення – звичайна тривалість таких відключень (для сповіщення «Мережі немає»)
            if (l.island) {
                val start = s.optLong("since", 0).takeIf { it > 0 } ?: l.tData
                try {
                    val sid = s.optString("sid")
                    if (sid.isNotEmpty()) Api(st.token).typicalOutage(sid, tz, start)?.let { s.put("typMed", it.first); s.put("typN", it.second) }
                } catch (e: Api.AuthException) { throw e } catch (e: Exception) {}
            } else { s.remove("typMed"); s.remove("typN") }
            st.state = s
            st.authError = false
            Notifier.check(applicationContext, s)
            try { weekly(applicationContext, st.token, cid, tz) } catch (e: Api.AuthException) { throw e } catch (e: Exception) {}
            st.lastError = ""
            StatusWidget.refreshAll(applicationContext)
            Result.success()
        } catch (e: Api.AuthException) {
            st.authError = true
            StatusWidget.refreshAll(applicationContext)
            Result.success()
        } catch (e: Exception) {
            st.lastError = e.message ?: e.javaClass.simpleName
            StatusWidget.refreshAll(applicationContext)
            Result.retry()
        }
    }

    /** Неділя після 19:00: підсумок тижня (пн–нд) і порівняння з попереднім – одне сповіщення на тиждень. */
    private fun weekly(ctx: Context, token: String, cid: String, tz: String) {
        if (!Settings.load(ctx).weekly) return
        val z = Api.zone(tz); val now = java.time.ZonedDateTime.now(z)
        if (now.dayOfWeek != java.time.DayOfWeek.SUNDAY || now.hour < 19) return
        val key = now.toLocalDate().toString()
        val p = ctx.getSharedPreferences("kstar_notify", Context.MODE_PRIVATE)
        if (p.getString("weekSent", "") == key) return
        val api = Api(token)
        fun week(endDay: java.time.LocalDate): Triple<Double, Double, Int> {
            var off = 0.0; var kwh = 0.0; var n = 0
            for (i in 0 until 7) api.daySummary(cid, endDay.minusDays(i.toLong()).toString())?.let { off += it.first; kwh += it.second; n++ }
            return Triple(off, kwh, n)
        }
        p.edit().putString("weekSent", key).apply() // одна спроба на тиждень, навіть якщо даних замало
        val cur = week(now.toLocalDate()); if (cur.third < 4) return
        val prev = week(now.toLocalDate().minusDays(7))
        val uk = Updater.isUk(ctx)
        fun t(u: String, e: String) = if (uk) u else e
        val dm = java.time.format.DateTimeFormatter.ofPattern("dd.MM")
        val from = now.toLocalDate().minusDays(6).format(dm); val to = now.toLocalDate().format(dm)
        val h = (cur.first / 60).roundToInt(); val pct = (cur.first / (cur.third * 1440) * 100).roundToInt()
        var text = t("Без світла $h год ($pct% часу), батарея віддала ${cur.second.roundToInt()} кВт·год.",
                     "Without power $h h ($pct% of the time), the battery gave ${cur.second.roundToInt()} kWh.")
        if (prev.third >= 4) {
            val ph = (prev.first / 60).roundToInt()
            text += " " + when {
                h > ph -> t("Це на ${h - ph} год більше, ніж минулого тижня.", "That is ${h - ph} h more than the week before.")
                h < ph -> t("Це на ${ph - h} год менше, ніж минулого тижня.", "That is ${ph - h} h less than the week before.")
                else -> t("Як і минулого тижня.", "Same as the week before.")
            }
        }
        Notifier.postWeekly(ctx, t("Тиждень $from–$to", "Week $from–$to"), text)
        p.edit().putString("weekSent", key).apply()
    }

    companion object {
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(15, TimeUnit.MINUTES).setConstraints(net).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("kstar-widget", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun now(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<UpdateWorker>().setConstraints(net).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("kstar-widget-now", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
