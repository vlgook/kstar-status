package io.github.vlgook.kstarstatus

import android.content.Context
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
