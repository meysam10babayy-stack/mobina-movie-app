package ir.mobinamovie.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var webView: WebView
    private lateinit var topProgress: ProgressBar
    private lateinit var errorOverlay: LinearLayout
    private lateinit var fullscreenContainer: FrameLayout

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var lastBackPressMs = 0L
    private var allowPullToRefresh = true
    private var cleanMobileUserAgent: String =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private data class PendingDownload(
        val url: String,
        val userAgent: String,
        val contentDisposition: String?,
        val mimeType: String?,
        val explicitName: String?
    )

    private var pendingDownload: PendingDownload? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback != null) {
            val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            callback.onReceiveValue(uris)
        }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingDownload
        pendingDownload = null
        if (granted && pending != null) {
            enqueueDownloadManager(pending)
        } else if (pending != null) {
            openInExternalBrowser(pending.url)
        }
    }

    private val downloadableExtensions = Regex(
        "\\.(mkv|mp4|avi|mov|webm|m4v|ts|srt|zip|rar|apk)(\\?|$)",
        RegexOption.IGNORE_CASE
    )

    private fun debugLog(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.d("MobinaMovie", msg)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_MobinaMovie)
        super.onCreate(savedInstanceState)

        // Safe edge-to-edge layout handling for Android 15 (API 35) & older
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        rootContainer = findViewById(R.id.rootContainer)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        webView = findViewById(R.id.webView)
        topProgress = findViewById(R.id.topProgress)
        errorOverlay = findViewById(R.id.errorOverlay)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            windowInsets
        }

        findViewById<Button>(R.id.retryBtn).setOnClickListener {
            errorOverlay.visibility = View.GONE
            webView.visibility = View.VISIBLE
            webView.loadUrl(BuildConfig.SITE_URL)
        }

        findViewById<Button>(R.id.openBrowserBtn).setOnClickListener {
            openInExternalBrowser(BuildConfig.SITE_URL)
        }

        setupSwipeRefresh()
        setupWebView()
        setupBackNavigation()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl(BuildConfig.SITE_URL)
        }
    }

    private fun setupSwipeRefresh() {
        swipeRefresh.setColorSchemeColors(
            Color.parseColor("#F5B400"),
            Color.parseColor("#E50914")
        )
        swipeRefresh.setProgressBackgroundColorSchemeColor(Color.parseColor("#151822"))
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            !allowPullToRefresh || webView.scrollY > 0 || customView != null
        }
        swipeRefresh.setOnRefreshListener {
            webView.reload()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        webView.setBackgroundColor(Color.parseColor("#0B0C10"))

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.setSupportMultipleWindows(false)

        val defaultUa = settings.userAgentString ?: cleanMobileUserAgent
        cleanMobileUserAgent = defaultUa.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+\\s+"), "")
        settings.userAgentString = "$defaultUa MobinaMovieApp/${BuildConfig.VERSION_NAME}"

        webView.addJavascriptInterface(MobinaAppBridge(), "MobinaApp")

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            debugLog("DownloadListener triggered: $mimeType")
            startNativeDownload(url, userAgent, contentDisposition, mimeType, null)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val req = request ?: return false
                // Allow embedded iframes (e.g. YouTube trailers) to load normally
                if (!req.isForMainFrame) return false
                val uri = req.url ?: return false
                val url = uri.toString()
                val scheme = uri.scheme?.lowercase() ?: ""

                return when (scheme) {
                    "intent" -> {
                        handleIntentUri(url)
                        true
                    }
                    "vlc" -> {
                        val inner = url.removePrefix("vlc://")
                        if (isSafeHttpUrl(inner)) {
                            openExternalVideoPlayer(inner, "org.videolan.vlc", "")
                        }
                        true
                    }
                    "market" -> {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {}
                        true
                    }
                    "http", "https" -> {
                        val host = uri.host?.lowercase() ?: ""
                        if (host == BuildConfig.SITE_HOST) {
                            // Direct API or same-origin HTML stays inside WebView
                            false
                        } else if (downloadableExtensions.containsMatchIn(uri.path ?: "") ||
                            downloadableExtensions.containsMatchIn(url)
                        ) {
                            startNativeDownload(url, cleanMobileUserAgent, null, null, null)
                            true
                        } else {
                            openInExternalBrowser(url)
                            true
                        }
                    }
                    else -> {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {}
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                errorOverlay.visibility = View.GONE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
                topProgress.visibility = View.GONE
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    debugLog("Main frame error: ${error?.errorCode}")
                    swipeRefresh.isRefreshing = false
                    topProgress.visibility = View.GONE
                    webView.visibility = View.GONE
                    errorOverlay.visibility = View.VISIBLE
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress in 1..99) {
                    topProgress.visibility = View.VISIBLE
                    topProgress.progress = newProgress
                } else {
                    topProgress.visibility = View.GONE
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    val intent = fileChooserParams?.createIntent()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                        }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = null
                    false
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                swipeRefresh.visibility = View.GONE
                fullscreenContainer.visibility = View.VISIBLE
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                setSystemBarsHidden(true)
            }

            override fun onHideCustomView() {
                exitFullscreenVideo()
            }
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreenVideo()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        val now = System.currentTimeMillis()
                        if (now - lastBackPressMs < 2000L) {
                            finish()
                        } else {
                            lastBackPressMs = now
                            Toast.makeText(
                                this@MainActivity,
                                getString(R.string.toast_exit),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        })
    }

    private fun exitFullscreenVideo() {
        if (customView == null) return
        fullscreenContainer.removeAllViews()
        fullscreenContainer.visibility = View.GONE
        swipeRefresh.visibility = View.VISIBLE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setSystemBarsHidden(false)
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun isSafeHttpUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }

    private fun isTrustedCallerOrigin(): Boolean {
        val current = webView.url ?: return false
        val host = try {
            Uri.parse(current).host?.lowercase() ?: ""
        } catch (_: Exception) {
            ""
        }
        return host == BuildConfig.SITE_HOST
    }

    private fun handleIntentUri(intentUrl: String) {
        try {
            val intent = Intent.parseUri(intentUrl, Intent.URI_INTENT_SCHEME)
            // Security hardening: strip component & selector from web-supplied intent URIs
            intent.component = null
            intent.selector = null
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            val targetPkg = intent.`package` ?: ""
            val dataUrl = intent.dataString ?: ""

            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                debugLog("Package not installed: $targetPkg")
            }

            // Fallback when ADM is not installed -> native DownloadManager
            if (targetPkg.startsWith("com.dv.adm") || targetPkg.startsWith("idm.internet.download")) {
                if (isSafeHttpUrl(dataUrl)) {
                    startNativeDownload(dataUrl, cleanMobileUserAgent, null, null, null)
                }
                return
            }

            // Fallback when MX Player or VLC is not installed -> open generic Android video chooser
            if (isSafeHttpUrl(dataUrl)) {
                Toast.makeText(this, getString(R.string.toast_no_player), Toast.LENGTH_SHORT).show()
                openExternalVideoPlayer(dataUrl, "", intent.getStringExtra("title") ?: "")
            } else {
                val fallbackUrl = intent.getStringExtra("browser_fallback_url")
                if (!fallbackUrl.isNullOrBlank() && isSafeHttpUrl(fallbackUrl)) {
                    openInExternalBrowser(fallbackUrl)
                }
            }
        } catch (e: Exception) {
            debugLog("Intent parse error: ${e.message}")
        }
    }

    private fun openExternalVideoPlayer(videoUrl: String, packageName: String, title: String) {
        if (!isSafeHttpUrl(videoUrl)) return
        val uri = Uri.parse(videoUrl.trim())
        val isDownloader = packageName.startsWith("com.dv.adm") ||
            packageName.startsWith("idm.internet.download")

        if (packageName.isNotBlank()) {
            val direct = Intent(Intent.ACTION_VIEW).apply {
                if (isDownloader) {
                    setData(uri)
                } else {
                    setDataAndType(uri, "video/*")
                }
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (title.isNotBlank()) putExtra("title", title.take(120))
            }
            try {
                startActivity(direct)
                return
            } catch (_: ActivityNotFoundException) {
                if (isDownloader) {
                    startNativeDownload(videoUrl, cleanMobileUserAgent, null, null, title.takeIf { it.isNotBlank() })
                    return
                }
                Toast.makeText(this, getString(R.string.toast_no_player), Toast.LENGTH_SHORT).show()
            }
        }

        // Generic Android video player chooser
        val chooserTarget = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (title.isNotBlank()) putExtra("title", title.take(120))
        }
        try {
            startActivity(Intent.createChooser(chooserTarget, "انتخاب پخش‌کننده ویدیو").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.toast_no_player_any), Toast.LENGTH_LONG).show()
        }
    }

    private fun startNativeDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        explicitName: String?
    ) {
        if (!isSafeHttpUrl(url)) return
        val req = PendingDownload(
            url = url.trim(),
            userAgent = userAgent?.takeIf { it.isNotBlank() } ?: cleanMobileUserAgent,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            explicitName = explicitName
        )

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingDownload = req
                Toast.makeText(this, getString(R.string.toast_storage_needed), Toast.LENGTH_SHORT).show()
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        enqueueDownloadManager(req)
    }

    private fun sanitizeFileName(raw: String, fallbackExt: String = ".mkv"): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(110)
        return if (cleaned.isBlank()) "MobinaMovie$fallbackExt" else cleaned
    }

    private fun enqueueDownloadManager(info: PendingDownload) {
        try {
            val guessed = if (!info.explicitName.isNullOrBlank()) {
                info.explicitName
            } else {
                val rawGuess = URLUtil.guessFileName(info.url, info.contentDisposition, info.mimeType)
                val urlExtMatch = downloadableExtensions.find(Uri.parse(info.url).path ?: info.url)
                if (urlExtMatch != null && (rawGuess.endsWith(".bin", ignoreCase = true) || !rawGuess.contains('.'))) {
                    val base = rawGuess.substringBeforeLast('.')
                    val realExt = urlExtMatch.groupValues[1].lowercase()
                    "$base.$realExt"
                } else {
                    rawGuess
                }
            }
            val safeName = sanitizeFileName(guessed)

            val request = DownloadManager.Request(Uri.parse(info.url)).apply {
                setTitle(safeName)
                setDescription("دانلود از مبینا مووی")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
                addRequestHeader("User-Agent", info.userAgent)
                val cookies = CookieManager.getInstance().getCookie(info.url)
                if (!cookies.isNullOrBlank()) {
                    addRequestHeader("Cookie", cookies)
                }
            }

            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, getString(R.string.toast_download_started), Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            debugLog("DownloadManager failed: ${e.message}")
            Toast.makeText(this, getString(R.string.toast_download_fallback), Toast.LENGTH_SHORT).show()
            openInExternalBrowser(info.url)
        }
    }

    private fun openInExternalBrowser(url: String) {
        if (!isSafeHttpUrl(url)) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        webView.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        fullscreenContainer.removeAllViews()
        webView.destroy()
        super.onDestroy()
    }

    inner class MobinaAppBridge {
        @JavascriptInterface
        fun isNativeApp(): Boolean = true

        @JavascriptInterface
        fun getAppVersion(): String = BuildConfig.VERSION_NAME

        @JavascriptInterface
        fun openPlayer(url: String, packageName: String, title: String) {
            runOnUiThread {
                if (isTrustedCallerOrigin() && isSafeHttpUrl(url)) {
                    openExternalVideoPlayer(url, packageName.trim(), title.trim())
                }
            }
        }

        @JavascriptInterface
        fun downloadFile(url: String, fileName: String) {
            runOnUiThread {
                if (isTrustedCallerOrigin() && isSafeHttpUrl(url)) {
                    startNativeDownload(url, cleanMobileUserAgent, null, null, fileName.trim().takeIf { it.isNotBlank() })
                }
            }
        }

        @JavascriptInterface
        fun openExternalUrl(url: String) {
            runOnUiThread {
                if (isTrustedCallerOrigin() && isSafeHttpUrl(url)) {
                    openInExternalBrowser(url)
                }
            }
        }

        @JavascriptInterface
        fun setPullToRefresh(enabled: Boolean) {
            runOnUiThread {
                if (isTrustedCallerOrigin()) {
                    allowPullToRefresh = enabled
                    swipeRefresh.isEnabled = enabled
                }
            }
        }
    }
}
