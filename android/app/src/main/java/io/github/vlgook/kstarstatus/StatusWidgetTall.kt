package io.github.vlgook.kstarstatus

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/** Високий віджет: усе, що в звичайному, плюс смуга графіка відключень на сьогодні. */
class StatusWidgetTall : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        StatusWidget.render(ctx, mgr, ids, true)
        UpdateWorker.schedule(ctx)
        UpdateWorker.now(ctx)
    }

    override fun onEnabled(ctx: Context) {
        UpdateWorker.schedule(ctx)
        UpdateWorker.now(ctx)
    }
}
