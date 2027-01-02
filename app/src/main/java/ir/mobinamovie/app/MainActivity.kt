package ir.mobinamovie.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val MAIN_SITE_URL = "https://mobina-movie.meysam10babayy147.workers.dev/"
        private const val MAIN_HEALTH_URL = "https://mobina-movie.meysam10babayy147.workers.dev/api/public/config"
        private const val LOCAL_ASSET_URL = "https://appassets.androidplatform.net/assets/index.html"
        private const val APP_UA_TAG = "MobinaMovieApp/2.0"
        private const val PROBE_TIMEOUT_MS = 3200
        private const val NATIVE_CONNECT_TIMEOUT_MS = 5500
        private const val NATIVE_READ_TIMEOUT_MS = 8500
        private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var assetLoader: WebViewAssetLoader

    private val ioPool = Executors.newFixedThreadPool(4)
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @Volatile
    private var isNationalMode: Boolean = false
    private var lastBackPressedAt: Long = 0L

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uris = if (result.resultCode == Activity.RESULT_OK) {
                WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            } else {
                null
            }
            filePathCallback?.onReceiveValue(uris)
            filePathCallback = null
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.statusBarColor = Color.parseColor("#0B0C10")
        window.navigationBarColor = Color.parseColor("#0B0C10")

        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        swipeRefresh = findViewById(R.id.swipeRefresh)
        webView = findViewById(R.id.webView)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)

        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        swipeRefresh.setColorSchemeColors(Color.parseColor("#F5B400"), Color.parseColor("#E50914"))
        swipeRefresh.setProgressBackgroundColorSchemeColor(Color.parseColor("#141722"))
        swipeRefresh.setOnRefreshListener {
            if (isNationalMode) {
                probeAndLoad(forceCheckMain = true)
            } else {
                webView.reload()
            }
        }

        configureWebView()
        setupBackNavigation()
        probeAndLoad(forceCheckMain = true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.allowFileAccess = false
        settings.allowContentAccess = true
        settings.setSupportZoom(false)
        settings.userAgentString = "${settings.userAgentString} $APP_UA_TAG"

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.setBackgroundColor(Color.parseColor("#0B0C10"))
        webView.addJavascriptInterface(MobinaBridge(), "MobinaApp")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return false
                val scheme = (uri.scheme ?: "").lowercase()
                val urlStr = uri.toString()

                if (scheme == "http" || scheme == "https") {
                    val host = (uri.host ?: "").lowercase()
                    val isOwnHost = host == "mobina-movie.meysam10babayy147.workers.dev" ||
                        host == "appassets.androidplatform.net"
                    if (isOwnHost) return false

                    // Open external links (Telegram, Instagram, etc.) outside WebView
                    openExternalUri(uri)
                    return true
                }

                // Handle intent:// or custom player schemes cleanly
                return try {
                    val intent = if (scheme == "intent") {
                        Intent.parseUri(urlStr, Intent.URI_INTENT_SCHEME)
                    } else {
                        Intent(Intent.ACTION_VIEW, uri)
                    }
                    startActivity(intent)
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                swipeRefresh.isRefreshing = false
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame && !isNationalMode) {
                    switchToNationalMode()
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame && !isNationalMode && errorResponse.statusCode >= 500) {
                    switchToNationalMode()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback = null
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
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                swipeRefresh.visibility = View.GONE
            }

            override fun onHideCustomView() {
                exitFullscreenVideo()
            }
        }
    }

    private fun exitFullscreenVideo() {
        val v = customView ?: return
        fullscreenContainer.removeView(v)
        fullscreenContainer.visibility = View.GONE
        swipeRefresh.visibility = View.VISIBLE
        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    exitFullscreenVideo()
                    return
                }
                if (webView.canGoBack()) {
                    webView.goBack()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressedAt < 2000L) {
                    finish()
                } else {
                    lastBackPressedAt = now
                    Toast.makeText(
                        this@MainActivity,
                        "برای خروج دوباره دکمه بازگشت را بزنید",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })
    }

    private fun probeAndLoad(forceCheckMain: Boolean) {
        if (!forceCheckMain && isNationalMode) {
            switchToNationalMode()
            return
        }
        swipeRefresh.isRefreshing = true
        ioPool.execute {
            val mainReachable = checkMainSiteReachable()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (mainReachable) {
                    isNationalMode = false
                    webView.loadUrl(MAIN_SITE_URL)
                } else {
                    switchToNationalMode()
                }
            }
        }
    }

    private fun switchToNationalMode() {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            isNationalMode = true
            swipeRefresh.isRefreshing = false
            webView.loadUrl(LOCAL_ASSET_URL)
        }
    }

    private fun checkMainSiteReachable(): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(MAIN_HEALTH_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = PROBE_TIMEOUT_MS
                readTimeout = PROBE_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", APP_UA_TAG)
            }
            conn.responseCode in 200..399
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun isSafePublicHttpUrl(rawUrl: String): Boolean {
        return try {
            val uri = Uri.parse(rawUrl)
            val scheme = (uri.scheme ?: "").lowercase()
            if (scheme != "http" && scheme != "https") return false
            val host = (uri.host ?: "").lowercase()
            if (host.isBlank() || host == "localhost" || host.endsWith(".local")) return false
            val addr = InetAddress.getByName(host)
            !(addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress)
        } catch (_: Exception) {
            false
        }
    }

    private fun openExternalUri(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "برنامه‌ای برای باز کردن این لینک پیدا نشد", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sanitizeFilename(rawName: String, urlStr: String): String {
        val fallback = Uri.parse(urlStr).lastPathSegment?.takeIf { it.isNotBlank() } ?: "MobinaMovie.mp4"
        val chosen = if (rawName.isNotBlank()) rawName else fallback
        return chosen
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(96)
            .ifBlank { "MobinaMovie.mp4" }
    }

    inner class MobinaBridge {

        @JavascriptInterface
        fun isNativeApp(): Boolean = true

        @JavascriptInterface
        fun isNationalMode(): Boolean = isNationalMode

        @JavascriptInterface
        fun retryMainSite() {
            ioPool.execute {
                val ok = checkMainSiteReachable()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (ok) {
                        isNationalMode = false
                        Toast.makeText(this@MainActivity, "اتصال به سرور اصلی برقرار شد", Toast.LENGTH_SHORT).show()
                        webView.loadUrl(MAIN_SITE_URL)
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            "سرور اصلی هنوز در دسترس نیست — در حالت نت ملی باقی ماندید",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }

        @JavascriptInterface
        fun setPullToRefresh(enabled: Boolean) {
            runOnUiThread {
                swipeRefresh.isEnabled = enabled
                if (!enabled) swipeRefresh.isRefreshing = false
            }
        }

        @JavascriptInterface
        fun openPlayer(url: String?, pkg: String?, title: String?) {
            val cleanUrl = (url ?: "").trim()
            if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return
            val targetPkg = (pkg ?: "").trim()
            val videoTitle = (title ?: "MobinaMovie").trim()

            runOnUiThread {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    if (targetPkg == "com.dv.adm") {
                        data = Uri.parse(cleanUrl)
                    } else {
                        setDataAndType(Uri.parse(cleanUrl), "video/*")
                        putExtra("title", videoTitle)
                    }
                    if (targetPkg.isNotEmpty()) {
                        setPackage(targetPkg)
                    }
                }
                try {
                    if (targetPkg.isEmpty()) {
                        startActivity(Intent.createChooser(intent, "انتخاب پخش‌کننده ویدیو"))
                    } else {
                        startActivity(intent)
                    }
                } catch (_: ActivityNotFoundException) {
                    val appLabel = when (targetPkg) {
                        "org.videolan.vlc" -> "VLC"
                        "com.mxtech.videoplayer.ad" -> "MX Player"
                        "com.mxtech.videoplayer.pro" -> "MX Player Pro"
                        "com.dv.adm" -> "ADM"
                        else -> "پخش‌کننده انتخابی"
                    }
                    Toast.makeText(
                        this@MainActivity,
                        "برنامه $appLabel روی گوشی نصب نیست",
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "خطا در اجرای پخش‌کننده", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun downloadFile(url: String?, filename: String?) {
            val cleanUrl = (url ?: "").trim()
            if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) return
            val safeName = sanitizeFilename((filename ?: "").trim(), cleanUrl)

            runOnUiThread {
                try {
                    val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    val req = DownloadManager.Request(Uri.parse(cleanUrl)).apply {
                        setTitle(safeName)
                        setDescription("دانلود از مبینا مووی")
                        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
                        setAllowedOverMetered(true)
                        setAllowedOverRoaming(true)
                    }
                    dm.enqueue(req)
                    Toast.makeText(this@MainActivity, "دانلود «$safeName» شروع شد", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    openExternalUri(Uri.parse(cleanUrl))
                }
            }
        }

        @JavascriptInterface
        fun nativeFetch(url: String?, reqId: String?) {
            val cleanUrl = (url ?: "").trim()
            val safeReqId = (reqId ?: "").replace(Regex("[^A-Za-z0-9_-]"), "")
            if (safeReqId.isEmpty()) return

            ioPool.execute {
                if (!isSafePublicHttpUrl(cleanUrl)) {
                    deliverNativeFetchResult(safeReqId, false, 400, "")
                    return@execute
                }
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = NATIVE_CONNECT_TIMEOUT_MS
                        readTimeout = NATIVE_READ_TIMEOUT_MS
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "okhttp/4.11.0")
                        setRequestProperty("Accept", "application/json")
                    }
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        deliverNativeFetchResult(safeReqId, false, code, "")
                        return@execute
                    }
                    val input = conn.inputStream
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_RESPONSE_BYTES) {
                            deliverNativeFetchResult(safeReqId, false, 413, "")
                            return@execute
                        }
                        out.write(buf, 0, read)
                    }
                    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    deliverNativeFetchResult(safeReqId, true, code, b64)
                } catch (_: Exception) {
                    deliverNativeFetchResult(safeReqId, false, 0, "")
                } finally {
                    conn?.disconnect()
                }
            }
        }
    }

    private fun deliverNativeFetchResult(reqId: String, ok: Boolean, status: Int, b64Body: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val js = "window.__onNativeFetchResult && window.__onNativeFetchResult('$reqId', $ok, $status, '$b64Body');"
            webView.evaluateJavascript(js, null)
        }
    }

    override fun onDestroy() {
        ioPool.shutdownNow()
        webView.stopLoading()
        webView.removeJavascriptInterface("MobinaApp")
        webView.destroy()
        super.onDestroy()
    }
}
