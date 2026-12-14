package id.my.indof1.app

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import id.my.indof1.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var networkMonitor: NetworkMonitor

    private val mainHandler = Handler(Looper.getMainLooper())
    private var startLightsStep = 0
    private var startLightsRunning = false
    private var initialLoadCompleted = false
    private var hadLoadError = false
    private var lastBackPressMs = 0L

    // Fullscreen video state
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    // Native file upload chooser (<input type="file"> for custom profile photos)
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = filePathCallback ?: return@registerForActivityResult
            filePathCallback = null
            val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            callback.onReceiveValue(uris)
        }

    private val startLightsRunnable = object : Runnable {
        override fun run() {
            if (!startLightsRunning) return
            val lights = listOf(
                binding.startLight1,
                binding.startLight2,
                binding.startLight3,
                binding.startLight4,
                binding.startLight5
            )
            val activeCount = startLightsStep % 6
            lights.forEachIndexed { idx, view ->
                val isOn = idx < activeCount
                view.setBackgroundResource(
                    if (isOn) R.drawable.bg_start_light_on else R.drawable.bg_start_light_off
                )
                view.animate()
                    .scaleX(if (isOn) 1.15f else 1.0f)
                    .scaleY(if (isOn) 1.15f else 1.0f)
                    .setDuration(180L)
                    .start()
            }
            startLightsStep += 1
            val nextDelay = if (activeCount == 5) 480L else 260L
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, true)
        setupCookies()
        setupWebView()
        setupOfflineButtons()
        setupBackNavigation()
        startLoadingAnimation()

        networkMonitor = NetworkMonitor(this) { isOnline ->
            handleConnectivityChange(isOnline)
        }
        networkMonitor.start()

        val initialUrl = resolveLaunchUrl(intent)
        if (networkMonitor.isCurrentlyOnline()) {
            binding.webView.loadUrl(initialUrl)
        } else {
            hadLoadError = true
            showOfflineUi(true)
            hideLoadingOverlayImmediate()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handleAppAuthCallback(intent)) return
        val deepUrl = resolveLaunchUrl(intent)
        if (deepUrl != BuildConfig.WEB_URL) {
            binding.webView.loadUrl(deepUrl)
        }
    }

    private fun handleAppAuthCallback(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (data.scheme != "indof1" || data.host != "auth") return false

        when (data.path) {
            "/complete" -> {
                val code = data.getQueryParameter("code")?.trim().orEmpty()
                if (code.isNotEmpty()) {
                    val exchangeUrl = "${BuildConfig.WEB_URL}/api/auth/app-exchange?code=${Uri.encode(code)}"
                    binding.webView.loadUrl(exchangeUrl)
                    return true
                }
            }
            "/error" -> {
                val reason = data.getQueryParameter("reason")?.trim().orEmpty()
                if (reason.isNotEmpty() && reason != "google_cancelled") {
                    Toast.makeText(this, "Login Google gagal ($reason)", Toast.LENGTH_SHORT).show()
                }
                return true
            }
        }
        return false
    }

    /**
     * Launches Google Sign-In directly in the user's preferred Custom Tabs browser (Chrome first,
     * falling back to default browser) WITHOUT triggering Android's "Open with" chooser dialog.
     */
    private fun launchGoogleSignInCustomTab(rawUri: Uri) {
        val appUri = rawUri.buildUpon()
            .appendQueryParameter("app", "1")
            .build()
        try {
            val darkColors = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(Color.parseColor("#090A0D"))
                .setNavigationBarColor(Color.parseColor("#090A0D"))
                .build()
            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(darkColors)
                .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()

            // Bind directly to user's default browser / Chrome Custom Tabs package so Android never asks!
            val preferredPackages = listOf(
                "com.android.chrome",
                "com.chrome.beta",
                "com.chrome.dev",
                "com.sec.android.app.sbrowser",
                "com.brave.browser",
                "com.microsoft.emmx"
            )
            val customTabsPkg = CustomTabsClient.getPackageName(this, preferredPackages, false)
            if (!customTabsPkg.isNullOrBlank()) {
                customTabsIntent.intent.setPackage(customTabsPkg)
            }
            customTabsIntent.launchUrl(this, appUri)
        } catch (_: Exception) {
            openExternalUri(appUri)
        }
    }

    private fun resolveLaunchUrl(intent: Intent?): String {
        val data = intent?.data
        if (data != null && data.scheme == "indof1" && data.host == "auth" && data.path == "/complete") {
            val code = data.getQueryParameter("code")?.trim().orEmpty()
            if (code.isNotEmpty()) {
                return "${BuildConfig.WEB_URL}/api/auth/app-exchange?code=${Uri.encode(code)}"
            }
        }
        if (data != null && data.scheme == "https" && data.host == "indof1.my.id") {
            return data.toString()
        }
        return BuildConfig.WEB_URL
    }

    /**
     * Enables persistent WebView cookie storage so the 30-day `indof1_session` login cookie
     * remains saved across app restarts and device reboots.
     */
    private fun setupCookies() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(binding.webView, true)
        cookieManager.flush()
    }

    private fun persistCookies() {
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val webView = binding.webView
        webView.setBackgroundColor(Color.parseColor("#090A0D"))
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            displayZoomControls = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Remove "; wv" token so Google OAuth sign-in is accepted cleanly inside WebView
            val cleanUa = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
            userAgentString = "$cleanUa INDOF1App/${BuildConfig.VERSION_NAME}"
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return false
                val scheme = (uri.scheme ?: "").lowercase()

                if (scheme == "http" || scheme == "https") {
                    val host = (uri.host ?: "").lowercase()
                    val path = uri.path ?: ""

                    // Intercept Google Sign-In and open in Chrome Custom Tabs (uses phone's Google accounts!)
                    if ((host == "indof1.my.id" || host.endsWith(".indof1.my.id")) &&
                        path.startsWith("/api/auth/google/start")
                    ) {
                        launchGoogleSignInCustomTab(uri)
                        return true
                    }

                    val keepInApp = host == "indof1.my.id" ||
                        host.endsWith(".indof1.my.id") ||
                        host.endsWith("google.com") ||
                        host.endsWith("googleusercontent.com") ||
                        host.endsWith("gstatic.com") ||
                        host.endsWith("hcaptcha.com") ||
                        host.endsWith("cloudflare.com")
                    if (keepInApp) {
                        return false
                    }
                    // Open external social/partner links in device browser
                    openExternalUri(uri)
                    return true
                }

                // Handle mailto:, tel:, whatsapp:, intent:, etc.
                openExternalUri(uri)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                hadLoadError = false
                if (initialLoadCompleted) {
                    binding.topProgressBar.visibility = View.VISIBLE
                    binding.topProgressBar.progress = 15
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                persistCookies()
                binding.topProgressBar.visibility = View.GONE
                if (!hadLoadError && networkMonitor.isCurrentlyOnline()) {
                    showOfflineUi(false)
                    if (!initialLoadCompleted) {
                        initialLoadCompleted = true
                        fadeOutLoadingOverlay()
                    }
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                if (!request.isForMainFrame) return
                val code = error.errorCode
                val isNetworkFailure = code == ERROR_HOST_LOOKUP ||
                    code == ERROR_CONNECT ||
                    code == ERROR_TIMEOUT ||
                    code == ERROR_IO ||
                    !networkMonitor.isCurrentlyOnline()
                if (isNetworkFailure) {
                    hadLoadError = true
                    binding.topProgressBar.visibility = View.GONE
                    hideLoadingOverlayImmediate()
                    showOfflineUi(true)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (!initialLoadCompleted) {
                    binding.loadingBar.progress = newProgress.coerceAtLeast(12)
                    binding.loadingStatusText.text = if (newProgress < 55) {
                        getString(R.string.loading_connecting)
                    } else {
                        getString(R.string.loading_telemetry)
                    }
                    if (newProgress >= 92 && !hadLoadError && networkMonitor.isCurrentlyOnline()) {
                        initialLoadCompleted = true
                        fadeOutLoadingOverlay()
                    }
                } else {
                    if (newProgress in 1..99) {
                        binding.topProgressBar.visibility = View.VISIBLE
                        binding.topProgressBar.progress = newProgress
                    } else {
                        binding.topProgressBar.visibility = View.GONE
                    }
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                binding.fullscreenContainer.apply {
                    removeAllViews()
                    addView(
                        view,
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    visibility = View.VISIBLE
                }
                binding.webContainer.visibility = View.GONE
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                setImmersiveSystemBars(true)
            }

            override fun onHideCustomView() {
                exitFullscreenVideo()
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply {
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
        }
    }

    private fun setupOfflineButtons() {
        binding.btnRetry.setOnClickListener {
            if (!networkMonitor.isCurrentlyOnline()) {
                Toast.makeText(this, R.string.offline_badge, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showOfflineUi(false)
            if (!initialLoadCompleted) {
                binding.loadingOverlay.alpha = 1f
                binding.loadingOverlay.visibility = View.VISIBLE
                startLoadingAnimation()
            }
            val current = binding.webView.url
            if (current.isNullOrBlank() || current == "about:blank") {
                binding.webView.loadUrl(BuildConfig.WEB_URL)
            } else {
                binding.webView.reload()
            }
        }

        binding.btnNetworkSettings.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handleConnectivityChange(isOnline: Boolean) {
        if (!isOnline) {
            showOfflineUi(true)
        } else {
            val wasOfflineVisible = binding.offlineOverlay.visibility == View.VISIBLE
            showOfflineUi(false)
            if (wasOfflineVisible) {
                Toast.makeText(this, R.string.toast_reconnected, Toast.LENGTH_SHORT).show()
                val current = binding.webView.url
                if (hadLoadError || current.isNullOrBlank() || current == "about:blank") {
                    hadLoadError = false
                    if (!initialLoadCompleted) {
                        binding.loadingOverlay.alpha = 1f
                        binding.loadingOverlay.visibility = View.VISIBLE
                        startLoadingAnimation()
                    }
                    binding.webView.loadUrl(
                        if (!current.isNullOrBlank() && current.startsWith("https://indof1.my.id")) {
                            current
                        } else {
                            BuildConfig.WEB_URL
                        }
                    )
                }
            }
        }
    }

    private fun showOfflineUi(show: Boolean) {
        if (show) {
            if (binding.offlineOverlay.visibility != View.VISIBLE) {
                binding.offlineOverlay.alpha = 0f
                binding.offlineOverlay.visibility = View.VISIBLE
                binding.offlineOverlay.animate().alpha(1f).setDuration(220L).start()
            }
        } else {
            if (binding.offlineOverlay.visibility == View.VISIBLE) {
                binding.offlineOverlay.animate()
                    .alpha(0f)
                    .setDuration(200L)
                    .withEndAction { binding.offlineOverlay.visibility = View.GONE }
                    .start()
            }
        }
    }

    private fun startLoadingAnimation() {
        startLightsRunning = true
        startLightsStep = 1
        mainHandler.removeCallbacks(startLightsRunnable)
        mainHandler.post(startLightsRunnable)
        // Subtle entrance scale on INDOF1 logo
        binding.loadingLogo.alpha = 0f
        binding.loadingLogo.scaleX = 0.92f
        binding.loadingLogo.scaleY = 0.92f
        binding.loadingLogo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(380L)
            .start()
    }

    private fun stopLoadingAnimation() {
        startLightsRunning = false
        mainHandler.removeCallbacks(startLightsRunnable)
    }

    private fun fadeOutLoadingOverlay() {
        stopLoadingAnimation()
        if (binding.loadingOverlay.visibility != View.VISIBLE) return
        binding.loadingOverlay.animate()
            .alpha(0f)
            .setDuration(320L)
            .withEndAction { binding.loadingOverlay.visibility = View.GONE }
            .start()
    }

    private fun hideLoadingOverlayImmediate() {
        stopLoadingAnimation()
        binding.loadingOverlay.visibility = View.GONE
    }

    private fun exitFullscreenVideo() {
        if (customView == null) return
        binding.fullscreenContainer.removeAllViews()
        binding.fullscreenContainer.visibility = View.GONE
        binding.webContainer.visibility = View.VISIBLE
        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setImmersiveSystemBars(false)
    }

    private fun setImmersiveSystemBars(immersive: Boolean) {
        val controller = WindowInsetsControllerCompat(window, binding.root)
        if (immersive) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    exitFullscreenVideo()
                    return
                }
                if (binding.webView.canGoBack()) {
                    binding.webView.goBack()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) {
                    persistCookies()
                    finish()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(this@MainActivity, R.string.toast_back_exit, Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun openExternalUri(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
        }
    }

    override fun onPause() {
        super.onPause()
        persistCookies()
        binding.webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        binding.webView.onResume()
    }

    override fun onStop() {
        super.onStop()
        persistCookies()
    }

    override fun onDestroy() {
        stopLoadingAnimation()
        networkMonitor.stop()
        persistCookies()
        binding.webView.apply {
            stopLoading()
            destroy()
        }
        super.onDestroy()
    }
}
