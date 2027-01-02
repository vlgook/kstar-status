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
import android.widget.ScrollView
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
            // круглий екран: по боках і зверху-знизу більші поля, щоб текст не обрізався
            val w = resources.displayMetrics.widthPixels
            setPadding((w * 0.13f).toInt(), (w * 0.16f).toInt(), (w * 0.13f).toInt(), (w * 0.2f).toInt())
        }
        val msg = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFFECEEF2.toInt())
            textSize = 13f
        }
        box.addView(msg)
        // прокручування пальцем і коронкою
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isVerticalScrollBarEnabled = false
            isFocusable = true
            isFocusableInTouchMode = true
            addView(box, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        box.minimumHeight = resources.displayMetrics.heightPixels
        setContentView(scroll)
        scroll.requestFocus()
        if (fromTile) {
            msg.text = t("Відкриваю KSTAR Статус на телефоні…", "Opening KSTAR Status on the phone…")
            Data.fetch(this, force = true)
            openOnPhone()
            Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2500)
        } else {
            msg.text = t("Додайте плитку «KSTAR Статус». На OnePlus і OPPO це робиться в OHealth на телефоні, на інших годинниках: свайп по циферблату вліво і «+».",
                "Add the “KSTAR Status” tile. On OnePlus and OPPO use OHealth on the phone; on other watches swipe left on the watch face and tap “+”.")
            val btn = TextView(this).apply {
                text = t("Відкрити на телефоні", "Open on phone")
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                textSize = 13f
                setPadding(28, 16, 28, 16)
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 60f; setColor(0xFF2459D6.toInt()) }
                setOnClickListener { openOnPhone() }
            }
            box.addView(btn, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 20 })
            Data.fetch(this, force = true)
        }
    }

    companion object {
        private val exec = Executors.newSingleThreadExecutor()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open", false)) {
            Data.fetch(this, force = true)
            openOnPhone()
            Handler(Looper.getMainLooper()).postDelayed({ finish() }, 2500)
        }
    }

    private fun openOnPhone() {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("kstarstatus://open")).addCategory(Intent.CATEGORY_BROWSABLE)
            RemoteActivityHelper(this, exec).startRemoteActivity(i)
        } catch (e: Exception) {}
    }
}
