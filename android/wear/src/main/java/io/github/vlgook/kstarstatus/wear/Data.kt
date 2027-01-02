package io.github.vlgook.kstarstatus.wear

import android.content.Context
import androidx.wear.tiles.TileService
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject
import java.util.concurrent.Executors

/** Останнє зведення від телефона (JSON, який формує WearSync у телефонному застосунку). */
object Data {
    const val PATH = "/kstar/status"
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastFetchAt = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kstar_wear", Context.MODE_PRIVATE)

    fun load(ctx: Context): JSONObject? =
        try { prefs(ctx).getString("j", null)?.let { JSONObject(it) } } catch (e: Exception) { null }

    fun lastSync(ctx: Context): Long = prefs(ctx).getLong("rx", 0L)

    /** Зберігає зведення й повертає true, лише якщо дані справді змінились (щоб не перемальовувати плитку дарма). */
    fun save(ctx: Context, j: String): Boolean {
        val p = prefs(ctx)
        val changed = p.getString("j", null) != j
        val e = p.edit().putLong("rx", System.currentTimeMillis())
        if (changed) e.putString("j", j)
        e.apply()
        return changed
    }

    fun requestTile(ctx: Context) {
        try { TileService.getUpdater(ctx).requestUpdate(KstarTile::class.java) } catch (e: Exception) {}
    }

    /** Підтягує останнє зведення з Wearable Data Layer і оновлює плитку, лише якщо воно нове. */
    fun fetch(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastFetchAt < 5_000L) return
        lastFetchAt = now
        val app = ctx.applicationContext
        exec.execute {
            try {
                val items = Tasks.await(Wearable.getDataClient(app).dataItems)
                var changed = false
                try {
                    for (item in items) if (item.uri.path == PATH) {
                        DataMapItem.fromDataItem(item).dataMap.getString("j")?.let { j ->
                            if (save(app, j)) changed = true
                        }
                    }
                } finally {
                    items.release()
                }
                if (changed) requestTile(app)
            } catch (e: Exception) {}
        }
    }
}
