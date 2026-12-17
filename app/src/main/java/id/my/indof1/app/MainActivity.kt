package id.my.indof1.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import id.my.indof1.app.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var networkMonitor: NetworkMonitor

    private val mainHandler = Handler(Looper.getMainLooper())
    // Matches indof1.my.id CSS token: --ease: cubic-bezier(0.16, 1, 0.3, 1)
    private val broadcastEase = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    private var entranceAnimator: AnimatorSet? = null
    private var exitAnimator: AnimatorSet? = null
    private var loadingProgressAnimator: ValueAnimator? = null
    private var topProgressAnimator: ValueAnimator? = null

    private var initialLoadCompleted = false
    private var isDismissingLoading = false
    private var hadLoadError = false
    private var lastBackPressMs = 0L
    private var loadingShownAtMs = 0L
    private var targetLoadingScaled = 0
    @StringRes
    private var currentLoadingStatusRes = R.string.loading_connecting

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

    private val slowLoadingRunnable = Runnable {
        if (!initialLoadCompleted && !isDismissingLoading && binding.loadingOverlay.visibility == View.VISIBLE) {
            updateLoadingStatusText(R.string.loading_slow)
            if (binding.btnLoadingRetry.visibility != View.VISIBLE) {
                binding.btnLoadingRetry.visibility = View.VISIBLE
                if (areAnimationsEnabled()) {
                    binding.btnLoadingRetry.alpha = 0f
                    binding.btnLoadingRetry.translationY = dpToPx(6f)
                    binding.btnLoadingRetry.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(260L)
                        .setInterpolator(broadcastEase)
                        .start()
                } else {
                    binding.btnLoadingRetry.alpha = 1f
                    binding.btnLoadingRetry.translationY = 0f
                }
            }
        }
    }

    private val dismissLoadingRunnable = Runnable {
        runLoadingExitChoreography()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, true)
        setupBrandWordmarks()
        setupWindowInsets()
        setupCookies()
        setupWebView()
        setupActionButtons()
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

    private fun setupBrandWordmarks() {
        applyBrandSpan(binding.loadingBrandWordmark)
        applyBrandSpan(binding.offlineBrandWordmark)
    }

    private fun applyBrandSpan(target: TextView) {
        val prefix = getString(R.string.brand_wordmark_prefix)
        val accent = getString(R.string.brand_wordmark_accent)
        val full = prefix + accent
        val span = SpannableString(full)
        val primaryColor = ContextCompat.getColor(this, R.color.indof1_text_primary)
        val accentColor = ContextCompat.getColor(this, R.color.indof1_red)
        span.setSpan(
            ForegroundColorSpan(primaryColor),
            0,
            prefix.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        span.setSpan(
            ForegroundColorSpan(accentColor),
            prefix.length,
            full.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        target.text = span
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.loadingOverlay) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val baseOfflinePad = dpToPx(24f).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.offlineScroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                baseOfflinePad + bars.left,
                baseOfflinePad + bars.top,
                baseOfflinePad + bars.right,
                baseOfflinePad + bars.bottom
            )
            insets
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
     * falling back to default browser) without triggering Android's chooser dialog.
     */
    private fun launchGoogleSignInCustomTab(rawUri: Uri) {
        val appUri = rawUri.buildUpon()
            .appendQueryParameter("app", "1")
            .build()
        try {
            val obsidian = ContextCompat.getColor(this, R.color.indof1_bg_obsidian)
            val darkColors = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(obsidian)
                .setNavigationBarColor(obsidian)
                .build()
            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(darkColors)
                .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()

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
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.indof1_bg_obsidian))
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
                    openExternalUri(uri)
                    return true
                }

                openExternalUri(uri)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                hadLoadError = false
                if (initialLoadCompleted) {
                    showTopProgress(15)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                persistCookies()
                hideTopProgress()
                if (!hadLoadError && networkMonitor.isCurrentlyOnline()) {
                    showOfflineUi(false)
                    if (!initialLoadCompleted) {
                        completeInitialLoadAndDismiss()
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
                    hideTopProgress(immediate = true)
                    hideLoadingOverlayImmediate()
                    showOfflineUi(true)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (!initialLoadCompleted) {
                    val effective = newProgress.coerceIn(18, 100)
                    animateLoadingProgress(effective)
                    val statusRes = when {
                        effective < 35 -> R.string.loading_connecting
                        effective < 80 -> R.string.loading_interface
                        else -> R.string.loading_telemetry
                    }
                    updateLoadingStatusText(statusRes)
                    if (newProgress >= 96 && !hadLoadError && networkMonitor.isCurrentlyOnline()) {
                        completeInitialLoadAndDismiss()
                    }
                } else {
                    if (newProgress in 1..99) {
                        showTopProgress(newProgress)
                    } else {
                        hideTopProgress()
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

    private fun setupActionButtons() {
        binding.btnRetry.setOnClickListener {
            if (!networkMonitor.isCurrentlyOnline()) {
                Toast.makeText(this, R.string.toast_still_offline, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showOfflineUi(false)
            if (!initialLoadCompleted) {
                binding.loadingOverlay.visibility = View.VISIBLE
                startLoadingAnimation()
            }
            reloadOrLoadHome()
        }

        binding.btnLoadingRetry.setOnClickListener {
            if (!networkMonitor.isCurrentlyOnline()) {
                hideLoadingOverlayImmediate()
                showOfflineUi(true)
                return@setOnClickListener
            }
            hadLoadError = false
            startLoadingAnimation()
            reloadOrLoadHome()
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

    private fun reloadOrLoadHome() {
        val current = binding.webView.url
        if (current.isNullOrBlank() || current == "about:blank") {
            binding.webView.loadUrl(BuildConfig.WEB_URL)
        } else {
            binding.webView.reload()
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
        val animated = areAnimationsEnabled()
        if (show) {
            if (binding.offlineOverlay.visibility != View.VISIBLE) {
                binding.offlineOverlay.animate().cancel()
                binding.offlineCard.animate().cancel()
                binding.offlineOverlay.visibility = View.VISIBLE
                if (animated) {
                    binding.offlineOverlay.alpha = 0f
                    binding.offlineCard.alpha = 0f
                    binding.offlineCard.translationY = dpToPx(12f)
                    binding.offlineOverlay.animate()
                        .alpha(1f)
                        .setDuration(220L)
                        .setInterpolator(broadcastEase)
                        .start()
                    binding.offlineCard.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(280L)
                        .setInterpolator(broadcastEase)
                        .start()
                } else {
                    binding.offlineOverlay.alpha = 1f
                    binding.offlineCard.alpha = 1f
                    binding.offlineCard.translationY = 0f
                }
            }
        } else {
            if (binding.offlineOverlay.visibility == View.VISIBLE) {
                binding.offlineOverlay.animate().cancel()
                binding.offlineCard.animate().cancel()
                if (animated) {
                    binding.offlineOverlay.animate()
                        .alpha(0f)
                        .setDuration(180L)
                        .setInterpolator(broadcastEase)
                        .withEndAction {
                            binding.offlineOverlay.visibility = View.GONE
                            binding.offlineCard.translationY = 0f
                            binding.offlineCard.alpha = 1f
                        }
                        .start()
                } else {
                    binding.offlineOverlay.visibility = View.GONE
                    binding.offlineOverlay.alpha = 1f
                    binding.offlineCard.translationY = 0f
                    binding.offlineCard.alpha = 1f
                }
            }
        }
    }

    private fun startLoadingAnimation() {
        stopLoadingAnimation()
        isDismissingLoading = false
        loadingShownAtMs = SystemClock.elapsedRealtime()
        targetLoadingScaled = 0
        currentLoadingStatusRes = R.string.loading_connecting

        binding.loadingOverlay.visibility = View.VISIBLE
        binding.loadingOverlay.alpha = 1f
        binding.loadingCenterGroup.alpha = 1f
        binding.loadingCenterGroup.translationY = 0f
        binding.btnLoadingRetry.visibility = View.GONE
        binding.btnLoadingRetry.alpha = 1f
        binding.btnLoadingRetry.translationY = 0f
        binding.loadingStatusText.alpha = 1f
        binding.loadingStatusText.setText(R.string.loading_connecting)
        binding.loadingBar.progress = 0
        binding.loadingPercentText.text = getString(R.string.loading_percent_fmt, 0)

        mainHandler.postDelayed(slowLoadingRunnable, SLOW_LOADING_TIMEOUT_MS)

        if (!areAnimationsEnabled()) {
            resetLoadingViewTransforms()
            setLoadingProgressImmediate(180)
            return
        }

        // Choreographed Swiss Broadcast entrance:
        // 1) Red brand pillar rises smoothly from its bottom pivot
        // 2) INDOF1 // STREAM text emerges horizontally to exact translationX = 0f (zero alignment drift)
        // 3) Precision 2dp progress track and domain anchor glide cleanly into place
        val pillar = binding.loadingBrandPillar
        val textGroup = binding.loadingBrandTextGroup
        val progressBlock = binding.loadingProgressBlock
        val footerGroup = binding.loadingFooterGroup

        pillar.pivotX = dpToPx(4f)
        pillar.pivotY = dpToPx(28f)
        pillar.scaleY = 0f
        pillar.alpha = 0f

        textGroup.alpha = 0f
        textGroup.translationX = -dpToPx(10f)

        progressBlock.alpha = 0f
        progressBlock.translationY = dpToPx(6f)

        footerGroup.alpha = 0f
        footerGroup.translationY = dpToPx(4f)

        val pillarScale = ObjectAnimator.ofFloat(pillar, View.SCALE_Y, 0f, 1f).apply {
            duration = 320L
            interpolator = broadcastEase
        }
        val pillarAlpha = ObjectAnimator.ofFloat(pillar, View.ALPHA, 0f, 1f).apply {
            duration = 240L
            interpolator = broadcastEase
        }

        val textSlide = ObjectAnimator.ofFloat(textGroup, View.TRANSLATION_X, -dpToPx(10f), 0f).apply {
            startDelay = 80L
            duration = 360L
            interpolator = broadcastEase
        }
        val textAlpha = ObjectAnimator.ofFloat(textGroup, View.ALPHA, 0f, 1f).apply {
            startDelay = 80L
            duration = 300L
            interpolator = broadcastEase
        }

        val progressSlide = ObjectAnimator.ofFloat(progressBlock, View.TRANSLATION_Y, dpToPx(6f), 0f).apply {
            startDelay = 160L
            duration = 340L
            interpolator = broadcastEase
        }
        val progressAlpha = ObjectAnimator.ofFloat(progressBlock, View.ALPHA, 0f, 1f).apply {
            startDelay = 160L
            duration = 300L
            interpolator = broadcastEase
        }

        val footerSlide = ObjectAnimator.ofFloat(footerGroup, View.TRANSLATION_Y, dpToPx(4f), 0f).apply {
            startDelay = 200L
            duration = 320L
            interpolator = broadcastEase
        }
        val footerAlpha = ObjectAnimator.ofFloat(footerGroup, View.ALPHA, 0f, 1f).apply {
            startDelay = 200L
            duration = 280L
            interpolator = broadcastEase
        }

        entranceAnimator = AnimatorSet().apply {
            playTogether(
                pillarScale,
                pillarAlpha,
                textSlide,
                textAlpha,
                progressSlide,
                progressAlpha,
                footerSlide,
                footerAlpha
            )
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    resetLoadingViewTransforms()
                }
            })
            start()
        }

        animateLoadingProgress(18, durationMs = 560L)
    }

    private fun resetLoadingViewTransforms() {
        binding.loadingBrandPillar.scaleY = 1f
        binding.loadingBrandPillar.alpha = 1f
        binding.loadingBrandTextGroup.translationX = 0f
        binding.loadingBrandTextGroup.alpha = 1f
        binding.loadingProgressBlock.translationY = 0f
        binding.loadingProgressBlock.alpha = 1f
        binding.loadingFooterGroup.translationY = 0f
        binding.loadingFooterGroup.alpha = 1f
    }

    private fun setLoadingProgressImmediate(scaledValue: Int) {
        val clamped = scaledValue.coerceIn(0, PROGRESS_MAX)
        targetLoadingScaled = clamped
        binding.loadingBar.progress = clamped
        binding.loadingPercentText.text = getString(R.string.loading_percent_fmt, clamped / 10)
    }

    private fun animateLoadingProgress(targetPercent: Int, durationMs: Long = 280L) {
        val clampedScaled = targetPercent.coerceIn(0, 100) * 10
        if (clampedScaled <= targetLoadingScaled) return
        targetLoadingScaled = clampedScaled

        loadingProgressAnimator?.cancel()
        if (!areAnimationsEnabled()) {
            setLoadingProgressImmediate(clampedScaled)
            return
        }

        val startVal = binding.loadingBar.progress
        loadingProgressAnimator = ValueAnimator.ofInt(startVal, clampedScaled).apply {
            duration = durationMs
            interpolator = broadcastEase
            addUpdateListener { anim ->
                val value = anim.animatedValue as Int
                binding.loadingBar.progress = value
                binding.loadingPercentText.text = getString(R.string.loading_percent_fmt, value / 10)
            }
            start()
        }
    }

    private fun updateLoadingStatusText(@StringRes nextRes: Int) {
        if (currentLoadingStatusRes == nextRes) return
        currentLoadingStatusRes = nextRes
        val statusView = binding.loadingStatusText
        statusView.animate().cancel()
        if (!areAnimationsEnabled()) {
            statusView.alpha = 1f
            statusView.setText(nextRes)
            return
        }
        statusView.animate()
            .alpha(0.25f)
            .setDuration(90L)
            .withEndAction {
                statusView.setText(nextRes)
                statusView.animate()
                    .alpha(1f)
                    .setDuration(150L)
                    .setInterpolator(broadcastEase)
                    .start()
            }
            .start()
    }

    private fun completeInitialLoadAndDismiss() {
        if (isDismissingLoading) return
        initialLoadCompleted = true
        isDismissingLoading = true
        mainHandler.removeCallbacks(slowLoadingRunnable)

        binding.btnLoadingRetry.visibility = View.GONE
        updateLoadingStatusText(R.string.loading_ready)
        animateLoadingProgress(100, durationMs = 200L)

        if (!areAnimationsEnabled()) {
            hideLoadingOverlayImmediate()
            return
        }

        val elapsed = SystemClock.elapsedRealtime() - loadingShownAtMs
        val minRemaining = (MIN_SPLASH_DISPLAY_MS - elapsed).coerceAtLeast(0L)
        val exitDelay = maxOf(200L, minRemaining)
        mainHandler.removeCallbacks(dismissLoadingRunnable)
        mainHandler.postDelayed(dismissLoadingRunnable, exitDelay)
    }

    private fun runLoadingExitChoreography() {
        if (binding.loadingOverlay.visibility != View.VISIBLE) return
        stopLoadingAnimation()

        val centerLift = ObjectAnimator.ofFloat(
            binding.loadingCenterGroup,
            View.TRANSLATION_Y,
            0f,
            -dpToPx(10f)
        ).apply {
            duration = 280L
            interpolator = broadcastEase
        }
        val centerFade = ObjectAnimator.ofFloat(binding.loadingCenterGroup, View.ALPHA, 1f, 0f).apply {
            duration = 240L
            interpolator = broadcastEase
        }
        val footerFade = ObjectAnimator.ofFloat(binding.loadingFooterGroup, View.ALPHA, 1f, 0f).apply {
            duration = 200L
            interpolator = broadcastEase
        }
        val overlayFade = ObjectAnimator.ofFloat(binding.loadingOverlay, View.ALPHA, 1f, 0f).apply {
            startDelay = 50L
            duration = 270L
            interpolator = broadcastEase
        }

        exitAnimator = AnimatorSet().apply {
            playTogether(centerLift, centerFade, footerFade, overlayFade)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    binding.loadingOverlay.visibility = View.GONE
                    binding.loadingOverlay.alpha = 1f
                    binding.loadingCenterGroup.translationY = 0f
                    binding.loadingCenterGroup.alpha = 1f
                    binding.loadingFooterGroup.alpha = 1f
                    isDismissingLoading = false
                }
            })
            start()
        }
    }

    private fun showTopProgress(percent: Int) {
        val bar = binding.topProgressBar
        bar.animate().cancel()
        if (bar.visibility != View.VISIBLE) {
            bar.alpha = 1f
            bar.progress = 0
            bar.visibility = View.VISIBLE
        }
        val target = percent.coerceIn(0, 100) * 10
        topProgressAnimator?.cancel()
        if (!areAnimationsEnabled()) {
            bar.progress = target
            return
        }
        topProgressAnimator = ValueAnimator.ofInt(bar.progress, target).apply {
            duration = 180L
            interpolator = broadcastEase
            addUpdateListener { anim ->
                bar.progress = anim.animatedValue as Int
            }
            start()
        }
    }

    private fun hideTopProgress(immediate: Boolean = false) {
        val bar = binding.topProgressBar
        if (bar.visibility != View.VISIBLE) return
        topProgressAnimator?.cancel()
        bar.animate().cancel()
        if (immediate || !areAnimationsEnabled()) {
            bar.visibility = View.GONE
            bar.alpha = 1f
            bar.progress = 0
            return
        }
        topProgressAnimator = ValueAnimator.ofInt(bar.progress, PROGRESS_MAX).apply {
            duration = 140L
            interpolator = broadcastEase
            addUpdateListener { anim ->
                bar.progress = anim.animatedValue as Int
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    bar.animate()
                        .alpha(0f)
                        .setDuration(200L)
                        .setInterpolator(broadcastEase)
                        .withEndAction {
                            bar.visibility = View.GONE
                            bar.alpha = 1f
                            bar.progress = 0
                        }
                        .start()
                }
            })
            start()
        }
    }

    private fun stopLoadingAnimation() {
        mainHandler.removeCallbacks(slowLoadingRunnable)
        mainHandler.removeCallbacks(dismissLoadingRunnable)
        entranceAnimator?.cancel()
        entranceAnimator = null
        exitAnimator?.cancel()
        exitAnimator = null
        loadingProgressAnimator?.cancel()
        loadingProgressAnimator = null
        binding.loadingStatusText.animate().cancel()
        binding.btnLoadingRetry.animate().cancel()
    }

    private fun hideLoadingOverlayImmediate() {
        stopLoadingAnimation()
        isDismissingLoading = false
        binding.loadingOverlay.visibility = View.GONE
        binding.loadingOverlay.alpha = 1f
        binding.loadingCenterGroup.translationY = 0f
        binding.loadingCenterGroup.alpha = 1f
        resetLoadingViewTransforms()
    }

    private fun areAnimationsEnabled(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            try {
                Settings.Global.getFloat(
                    contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                ) > 0f
            } catch (_: Exception) {
                true
            }
        }
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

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
        topProgressAnimator?.cancel()
        topProgressAnimator = null
        mainHandler.removeCallbacksAndMessages(null)
        networkMonitor.stop()
        persistCookies()
        binding.webView.apply {
            stopLoading()
            destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val PROGRESS_MAX = 1000
        private const val MIN_SPLASH_DISPLAY_MS = 480L
        private const val SLOW_LOADING_TIMEOUT_MS = 12_000L
    }
}
