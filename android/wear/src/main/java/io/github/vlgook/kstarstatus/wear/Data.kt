package io.github.vlgook.kstarstatus.wear

import android.content.Context
import androidx.wear.tiles.TileService
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject

/** Останнє зведення від телефона (JSON, який формує WearSync у телефонному застосунку). */
object Data {
    const val PATH = "/kstar/status"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kstar_wear", Context.MODE_PRIVATE)

    fun load(ctx: Context): JSONObject? =
        try { prefs(ctx).getString("j", null)?.let { JSONObject(it) } } catch (e: Exception) { null }

    fun save(ctx: Context, j: String) {
        prefs(ctx).edit().putString("j", j).putLong("rx", System.currentTimeMillis()).apply()
    }

    fun requestTile(ctx: Context) {
        try { TileService.getUpdater(ctx).requestUpdate(KstarTile::class.java) } catch (e: Exception) {}
    }

    /** Якщо даних ще немає (плитку щойно додали) – беремо останні з Data Layer. */
    fun fetch(ctx: Context) {
        Thread {
            try {
                val items = Tasks.await(Wearable.getDataClient(ctx).dataItems)
                var got = false
                try {
                    for (item in items) if (item.uri.path == PATH) {
                        DataMapItem.fromDataItem(item).dataMap.getString("j")?.let { j -> save(ctx, j); got = true }
                    }
                } finally {
                    items.release()
                }
                if (got) requestTile(ctx)
            } catch (e: Exception) {}
        }.start()
    }
}
