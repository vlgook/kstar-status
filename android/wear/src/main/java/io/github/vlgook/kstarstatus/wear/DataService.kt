package io.github.vlgook.kstarstatus.wear

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

/** Приймає зведення від телефона й оновлює плитку. */
class DataService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        var got = false
        for (e in events) {
            if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == Data.PATH) {
                DataMapItem.fromDataItem(e.dataItem).dataMap.getString("j")?.let {
                    if (Data.save(this, it)) got = true
                }
            }
        }
        if (got) Data.requestTile(this)
    }
}
