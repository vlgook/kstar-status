package io.github.vlgook.kstarstatus

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/**
 * Одне вікно з порталом KSTAR Sync. На кожну сторінку порталу підвантажується android.js:
 * після входу він показує сторінку статусів, а кнопками «↩ Портал» / «⚡ Статус» перемикає між ними.
 * Адреси vlgook.github.io/kstar-status/ лишилися в коді для сумісності, але файли за ними
 * WebView отримує з APK (див. [BundledWeb]), а не з GitHub Pages.
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var docStart = false

    private val portal = "https://sync.ksdatacloud.com/"
    private val loader = """
        (function(){ if (window.__kstarAndroidLoader) return; window.__kstarAndroidLoader = true;
          var s = document.createElement('script');
          s.src = 'https://vlgook.github.io/kstar-status/android/web/android.js?v=' + Math.floor(Date.now() / 600000);
          (document.head || document.documentElement).appendChild(s); })();
    """.trimIndent()

    private fun isPortal(u: Uri?) = u != null && u.scheme == "https" &&
        (u.host == "ksdatacloud.com" || (u.host ?: "").endsWith(".ksdatacloud.com"))

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        web = WebView(this)
        // WebView сам не відступає від рядка стану й панелі навігації – відступи робить контейнер навколо нього
        val root = android.widget.FrameLayout(this)
        root.addView(web, android.widget.FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportMultipleWindows(false)
            // версія застосунку видна сторінці статусів (navigator.userAgent)
            userAgentString = "$userAgentString KstarStatusAndroid/${BuildConfig.VERSION_NAME}"
        }
        CookieManager.getInstance().setAcceptCookie(true)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        val origins = setOf("https://sync.ksdatacloud.com", "https://*.ksdatacloud.com")
        // зв'язок сторінки із застосунком: токен і зведення для віджета (лише зі сторінок порталу)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "KstarAndroid", origins) { _, msg, origin, isMainFrame, reply ->
                if (isMainFrame && isPortal(origin)) onPageMessage(msg.data ?: "", reply)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, loader, origins)
            docStart = true
        }

        // service worker порталу, якщо він є, теж не повинен тягнути код з GitHub Pages
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(object : ServiceWorkerClientCompat() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
                    BundledWeb.intercept(applicationContext, request.url)
            })
        }

        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            // dash.html, disclaimer.js і android.js – з APK, не з мережі
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? =
                BundledWeb.intercept(applicationContext, req.url)
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                if (isPortal(req.url)) return false
                // інші сайти (GitHub, довідка) – у звичайному браузері (лише http/https)
                if (req.url.scheme?.lowercase() in setOf("http", "https")) {
                    try { startActivity(Intent(Intent.ACTION_VIEW, req.url)) } catch (e: Exception) {}
                }
                return true
            }
            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (!docStart && isPortal(Uri.parse(url ?: ""))) view.evaluateJavascript(loader, null)
            }
            override fun onPageFinished(view: WebView, url: String?) {
                if (!docStart && isPortal(Uri.parse(url ?: ""))) view.evaluateJavascript(loader, null)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })

        pendingTab = intent?.getStringExtra("tab")
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) web.loadUrl(portal)
        UpdateWorker.schedule(applicationContext)
        Notifier.ensureChannel(applicationContext)
        // Android 13+: дозвіл на сповіщення питаємо один раз
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notifyPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private var pendingTest = false
    private val notifyPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (pendingTest && ok) Notifier.test(applicationContext)
        else if (pendingTest && !ok) {
            // дозвіл раніше відхилено назавжди – відкриваємо налаштування сповіщень застосунку
            openNotificationSettings()
        }
        pendingTest = false
    }

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (e: Exception) {}
    }

    private fun onPageMessage(raw: String, reply: androidx.webkit.JavaScriptReplyProxy) {
        val m = try { JSONObject(raw) } catch (e: Exception) { return }
        val st = Store(applicationContext)
        when (m.optString("t")) {
            "getSettings" -> {
                val out = JSONObject().put("t", "settings").put("d", Settings.load(applicationContext).toJson()).toString()
                try { reply.postMessage(out) } catch (e: Exception) {}
                // запасний шлях: напряму викликаємо обробник на сторінці
                web.evaluateJavascript("window.__kstarApp && window.__kstarApp(" + JSONObject.quote(out) + ")", null)
            }
            "getGpvLog" -> {
                val out = JSONObject().put("t", "gpvLog").put("d", GpvAlarms.log(applicationContext)).toString()
                try { reply.postMessage(out) } catch (e: Exception) {}
                web.evaluateJavascript("window.__kstarApp && window.__kstarApp(" + JSONObject.quote(out) + ")", null)
            }
            "gpv" -> {
                val d = m.optJSONObject("d") ?: JSONObject()
                GpvAlarms.setSource(applicationContext, d.optString("url"), d.optString("g"), d.optString("name"), d.optString("fmt", "dtek"), d.optString("cpu"))
                Thread { try { GpvAlarms.refresh(applicationContext) } catch (e: Exception) {} }.start()
            }
            "setSettings" -> {
                Settings.save(applicationContext, Settings.fromJson(m.optJSONObject("d")))
                Thread { try { GpvAlarms.refresh(applicationContext) } catch (e: Exception) {} }.start()
                StatusWidget.refreshAll(applicationContext)
                Notifier.check(applicationContext, st.state)
            }
            "testNotify" -> {
                if (Notifier.permitted(applicationContext)) Notifier.test(applicationContext)
                else if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    pendingTest = true; notifyPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else openNotificationSettings()
            }
            "auth" -> {
                val tok = m.optString("token")
                val lang = m.optString("lang")
                val changed = tok != st.token || lang != st.lang
                val langChanged = lang != st.lang
                st.token = tok
                st.lang = lang
                if (tok.isNotEmpty()) st.authError = false
                if (changed) StatusWidget.refreshAll(applicationContext)
                // тексти запланованих сповіщень за графіком – новою мовою
                if (langChanged) Thread { try { GpvAlarms.refresh(applicationContext) } catch (e: Exception) {} }.start()
            }
            "summary" -> {
                val d = m.optJSONObject("d") ?: return
                val s = st.state
                val sameStation = s.optString("sid") == d.optString("sid")
                val prevIsland = s.optBoolean("island")
                // інша станція – починаємо з чистого стану
                val fresh = if (sameStation) s else JSONObject()
                for (k in d.keys()) fresh.put(k, d.get(k))
                if (sameStation && !d.has("since") && fresh.optBoolean("island") != prevIsland) fresh.remove("since")
                fresh.put("at", System.currentTimeMillis())
                st.state = fresh
                Notifier.check(applicationContext, fresh)
                goPending()
                st.authError = false
                StatusWidget.refreshAll(applicationContext)
            }
        }
    }

    // нова версія застосунку: перевіряємо при відкритті (не частіше ніж раз на 6 год), вікно – раз за запуск
    private var updateShown = false
    override fun onResume() {
        super.onResume()
        if (updateShown) return
        Thread {
            val r = Updater.available(applicationContext, 6 * 3600_000L) ?: return@Thread
            runOnUiThread { if (!updateShown && !isFinishing) showUpdate(r) }
        }.start()
    }

    private fun showUpdate(r: Updater.Rel) {
        updateShown = true
        val uk = Updater.isUk(this)
        val notes = Updater.notes(r.body, uk)
        val msg = (if (uk) "Встановлено ${BuildConfig.VERSION_NAME}, доступна ${r.version}." else "Installed ${BuildConfig.VERSION_NAME}, available ${r.version}.") +
            (if (notes.isNotEmpty()) (if (uk) "\n\nЩо нового:\n" else "\n\nWhat's new:\n") + notes else "") +
            (if (uk) "\n\nAPK завантажиться з GitHub. Відкрийте його і встановіть поверх поточної версії – вхід і налаштування збережуться."
             else "\n\nThe APK downloads from GitHub. Open it and install over the current version; sign-in and settings are kept.")
        android.app.AlertDialog.Builder(this)
            .setTitle(if (uk) "Доступне оновлення" else "Update available")
            .setMessage(msg)
            .setPositiveButton(if (uk) "Оновити" else "Update") { _, _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.APK))) } catch (e: Exception) {}
            }
            .setNegativeButton(if (uk) "Пізніше" else "Later", null)
            .show()
    }

    // ярлик з іконки застосунку: закладка або живий режим; виконуємо, щойно сторінка статусів готова (прислала summary)
    private var pendingTab: String? = null
    private fun goPending() {
        val v = pendingTab ?: return
        if (v !in setOf("now", "out", "en", "bat", "ch", "live")) { pendingTab = null; return }
        pendingTab = null
        web.post { web.evaluateJavascript("window.__kstarGo && window.__kstarGo('" + v + "')", null) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("tab")?.let { pendingTab = it; goPending() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
