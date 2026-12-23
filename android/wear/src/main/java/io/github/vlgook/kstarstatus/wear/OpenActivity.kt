package io.github.vlgook.kstarstatus.wear

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.wear.remote.interactions.RemoteActivityHelper
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Екран на годиннику. З плитки (extra open=true) одразу відкриває застосунок на телефоні;
 * зі списку застосунків – підказує, як додати плитку.
 */
class OpenActivity : Activity() {
    private val uk: Boolean get() = Data.load(this)?.optBoolean("uk", Locale.getDefault().language == "uk")
        ?: (Locale.getDefault().language == "uk")
    private fun t(u: String, e: String) = if (uk) u else e

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fromTile = intent?.getBooleanExtra("open", false) == true
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            val p = (resources.displayMetrics.widthPixels * 0.12f).toInt()
            setPadding(p, p, p, p)
        }
        val msg = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFFECEEF2.toInt())
            textSize = 14f
        }
        box.addView(msg)
        setContentView(box)
        if (fromTile) {
            msg.text = t("Відкриваю KSTAR Статус на телефоні…", "Opening KSTAR Status on the phone…")
            openOnPhone()
            Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2500)
        } else {
            msg.text = t("Додайте плитку «KSTAR Статус»: проведіть по циферблату вліво й натисніть «+» (на OnePlus і OPPO – у застосунку OHealth на телефоні).\n\nДані надходять із застосунку на телефоні.",
                "Add the “KSTAR Status” tile: swipe left on the watch face and tap “+” (on OnePlus and OPPO – in the OHealth app on the phone).\n\nData comes from the phone app.")
            val btn = TextView(this).apply {
                text = t("Відкрити на телефоні", "Open on phone")
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                textSize = 14f
                setPadding(24, 14, 24, 14)
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 60f; setColor(0xFF2459D6.toInt()) }
                setOnClickListener { openOnPhone() }
            }
            box.addView(btn, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 20 })
            Data.fetch(this)
        }
    }

    private fun openOnPhone() {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("kstarstatus://open")).addCategory(Intent.CATEGORY_BROWSABLE)
            RemoteActivityHelper(this, Executors.newSingleThreadExecutor()).startRemoteActivity(i)
        } catch (e: Exception) {}
    }
}
