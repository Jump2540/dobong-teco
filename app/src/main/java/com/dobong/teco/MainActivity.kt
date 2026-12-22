package com.dobong.teco

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var rootContainer: View
    private lateinit var statusBarSpacer: View
    private lateinit var navBarSpacer: View
    private lateinit var vault: CredentialVault
    private lateinit var endpointRepo: PrefsServerEndpointRepository
    private val httpClient = DobongHttpClient()
    private val ioExecutor: ExecutorService = ThreadPoolExecutor(
        4, 12, 30L, TimeUnit.SECONDS, LinkedBlockingQueue(96)
    ).apply { allowCoreThreadTimeOut(true) }

    private val activeBatchCancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val results = if (result.resultCode == RESULT_OK && result.data?.data != null) {
            arrayOf(result.data!!.data!!)
        } else null
        fileUploadCallback?.onReceiveValue(results)
        fileUploadCallback = null
    }

    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null
    private var backPressedTime = 0L
    @Volatile private var isPageLoaded = false
    @Volatile private var isDarkThemeActive = true
    private var hasAppliedThemeChrome = false
    private var currentStatusColor = Color.parseColor("#0D0D0D")
    private var currentNavColor = Color.parseColor("#121212")
    private var themeAnimator: ValueAnimator? = null
    private var pendingReportJson: String? = null
    private var lastNetworkSnapshotJson = ""

    private val assetLoader: WebViewAssetLoader by lazy {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        System.setProperty("http.keepAlive", "true")
        System.setProperty("http.maxConnections", "16")
        DobongReservationService.ensureTlsInstalled(this)
        instanceRef = WeakReference(this)

        val prefs = DobongReservationService.getPrefs(this)
        vault = CredentialVault.create(this)
        endpointRepo = PrefsServerEndpointRepository(prefs)

        setContentView(R.layout.activity_main)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        rootContainer = findViewById(R.id.rootContainer)
        statusBarSpacer = findViewById(R.id.statusBarSpacer)
        navBarSpacer = findViewById(R.id.navBarSpacer)
        applySystemThemeChrome(prefs.getBoolean(KEY_UI_DARK_THEME, true))

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            statusBarSpacer.layoutParams = statusBarSpacer.layoutParams.apply { height = bars.top }
            navBarSpacer.layoutParams = navBarSpacer.layoutParams.apply { height = maxOf(bars.bottom, ime.bottom) }
            view.setPadding(bars.left, 0, bars.right, 0)
            updateSystemSpacerColors(isDarkThemeActive)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(rootContainer)

        DobongReservationService.restoreScheduleOnBoot(this)

        webView = findViewById(R.id.webView)
        configureWebView()
        registerNetworkMonitor()

        pendingReportJson = intent?.getStringExtra(DobongReservationService.EXTRA_REPORT_JSON)
            ?: ExecutionJournal.consumeInterruptedRecoveryReport(ExecutionJournal.PrefsJournalStore(prefs))

        webView.loadUrl(APP_ASSET_URL)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){return (window.handleAppBackPress && window.handleAppBackPress())?'true':'false';})()"
                ) { res ->
                    if (res != "\"true\"" && res != "true") {
                        val now = System.currentTimeMillis()
                        if (now - backPressedTime < 2_000L) {
                            finish()
                        } else {
                            backPressedTime = now
                            if (isPageLoaded) {
                                evalJs("showToast", "'뒤로' 버튼을 한 번 더 누르면 종료됩니다.", "info")
                            } else {
                                Toast.makeText(this@MainActivity, "'뒤로' 버튼을 한 번 더 누르면 종료됩니다.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(DobongReservationService.EXTRA_REPORT_JSON)?.let { r ->
            pendingReportJson = r
            if (isPageLoaded) evalJs("onBatchReport", r)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.onResume()
        applySystemThemeChrome(DobongReservationService.getPrefs(this).getBoolean(KEY_UI_DARK_THEME, true))
        if (isPageLoaded) {
            evalJs("onAppResumed")
            pushNetworkStateToJs(force = true)
        }
    }

    override fun onPause() {
        if (isPageLoaded) evalJs("onAppPaused")
        if (::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applySystemThemeChrome(DobongReservationService.getPrefs(this).getBoolean(KEY_UI_DARK_THEME, true))
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) instanceRef = null
        themeAnimator?.cancel()
        connectivityCallback?.let { cb ->
            runCatching {
                (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(cb)
            }
        }
        activeBatchCancelFlags.values.forEach { it.set(true) }
        activeBatchCancelFlags.clear()
        ioExecutor.shutdownNow()
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.removeJavascriptInterface("AndroidBridge")
            webView.destroy()
        }
        DobongReservationService.stopServiceIfIdle(this)
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        webView.setBackgroundColor(Color.parseColor(if (isDarkThemeActive) "#0D0D0D" else "#F5F5F5"))
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            textZoom = 100
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val resp = assetLoader.shouldInterceptRequest(request.url) ?: return null
                if (request.url.toString().startsWith("https://appassets.androidplatform.net/assets/tool.html")) {
                    val headers = HashMap(resp.responseHeaders ?: emptyMap())
                    headers["Content-Security-Policy"] =
                        "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self' data:; connect-src 'none';"
                    resp.responseHeaders = headers
                }
                return resp
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url.startsWith("https://appassets.androidplatform.net/")) return false
                openAllowedExternalUrl(url)
                return true
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                // Strictly reject invalid TLS certificates
                handler.cancel()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                isPageLoaded = true
                pushNetworkStateToJs(force = true)
                pendingReportJson?.let { rep ->
                    pendingReportJson = null
                    evalJs("onBatchReport", rep)
                }
                val prefs = DobongReservationService.getPrefs(this@MainActivity)
                prefs.getString(DobongReservationService.KEY_LAST_EXECUTION_REPORT_JSON, null)?.let { lastRep ->
                    evalJs("onHydrateLastReport", lastRep)
                }
                prefs.getString(DobongReservationService.KEY_LAST_PREWARM_SYNC_JSON, null)?.let { lastSync ->
                    evalJs("onPreWarmCompleted", lastSync)
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                Toast.makeText(this@MainActivity, "화면 프로세스가 재시작됩니다.", Toast.LENGTH_SHORT).show()
                recreate()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                return runCatching {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "application/json"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                    fileChooserLauncher.launch(intent)
                    true
                }.getOrDefault(false)
            }
        }

        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = pushNetworkStateToJs()
            override fun onLost(network: Network) = pushNetworkStateToJs()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = pushNetworkStateToJs()
        }
        connectivityCallback = cb
        runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) cm.registerDefaultNetworkCallback(cb) }
    }

    private fun pushNetworkStateToJs(force: Boolean = false) {
        val snap = runCatching { AndroidRuntimePolicy.inspectNetworkState(this).toJson().toString() }.getOrNull() ?: return
        if (!force && snap == lastNetworkSnapshotJson) return
        lastNetworkSnapshotJson = snap
        if (isPageLoaded) evalJs("onNetworkStateChanged", snap)
    }

    private fun applySystemThemeChrome(isDark: Boolean) {
        isDarkThemeActive = isDark
        DobongReservationService.getPrefs(this).edit().putBoolean(KEY_UI_DARK_THEME, isDark).apply()
        val targetStatus = Color.parseColor(if (isDark) "#0D0D0D" else "#F5F5F5")
        val targetNav = Color.parseColor(if (isDark) "#121212" else "#FFFFFF")
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark

        if (!hasAppliedThemeChrome) {
            hasAppliedThemeChrome = true
            currentStatusColor = targetStatus
            currentNavColor = targetNav
            updateBarColors(targetStatus, targetNav)
            return
        }
        themeAnimator?.cancel()
        val startStatus = currentStatusColor
        val startNav = currentNavColor
        val eval = ArgbEvaluator()
        themeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                val s = eval.evaluate(f, startStatus, targetStatus) as Int
                val n = eval.evaluate(f, startNav, targetNav) as Int
                currentStatusColor = s
                currentNavColor = n
                updateBarColors(s, n)
            }
            start()
        }
    }

    private fun updateSystemSpacerColors(isDark: Boolean) {
        statusBarSpacer.setBackgroundColor(Color.parseColor(if (isDark) "#0D0D0D" else "#F5F5F5"))
        navBarSpacer.setBackgroundColor(Color.parseColor(if (isDark) "#121212" else "#FFFFFF"))
    }

    private fun updateBarColors(statusColor: Int, navColor: Int) {
        @Suppress("DEPRECATION")
        window.statusBarColor = statusColor
        @Suppress("DEPRECATION")
        window.navigationBarColor = navColor
        statusBarSpacer.setBackgroundColor(statusColor)
        navBarSpacer.setBackgroundColor(navColor)
        if (::webView.isInitialized) webView.setBackgroundColor(statusColor)
    }

    private fun evalJs(functionName: String, vararg args: Any?) {
        val script = JsBridgeSerializer.buildCall(functionName, *args)
        runOnUiThread {
            if (::webView.isInitialized && !isDestroyed) {
                webView.evaluateJavascript(script, null)
            }
        }
    }

    private fun openAllowedExternalUrl(rawUrl: String): Boolean {
        val safe = runCatching { ServerEndpointConfig.validateDobongUrl(rawUrl, false) }.getOrNull() ?: return false
        return runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)))
            true
        }.getOrDefault(false)
    }

    inner class AndroidBridge {

        @JavascriptInterface
        fun getAppInfoNative(): String = JSONObject().apply {
            put("appName", "도봉 테코")
            put("versionName", BuildConfig.VERSION_NAME)
            put("versionCode", BuildConfig.VERSION_CODE)
            put("packageName", packageName)
            put("facilities", DobongFacilities.toJsonArray())
            put("darkTheme", DobongReservationService.getPrefs(this@MainActivity).getBoolean(KEY_UI_DARK_THEME, true))
        }.toString()

        @JavascriptInterface
        fun setSystemThemeNative(isDark: Boolean) {
            runOnUiThread { applySystemThemeChrome(isDark) }
        }

        @JavascriptInterface
        fun hapticNative(kind: String) {
            runOnUiThread {
                val code = when (kind) {
                    "confirm" -> HapticFeedbackConstants.CONFIRM
                    "light" -> HapticFeedbackConstants.CLOCK_TICK
                    else -> HapticFeedbackConstants.VIRTUAL_KEY
                }
                if (::webView.isInitialized) webView.performHapticFeedback(code)
            }
        }

        @JavascriptInterface
        fun openMypageNative(pathOrUrl: String): Boolean {
            val target = when {
                pathOrUrl.startsWith("https://") -> pathOrUrl
                pathOrUrl.startsWith("/") -> "${ServerEndpointConfig.DEFAULT_YEYAK_BASE_URL}$pathOrUrl"
                else -> "${ServerEndpointConfig.DEFAULT_YEYAK_BASE_URL}/mypage/rlist.php"
            }
            return openAllowedExternalUrl(target)
        }

        @JavascriptInterface
        fun getNetworkStateNative(): String =
            AndroidRuntimePolicy.inspectNetworkState(this@MainActivity).toJson().toString()

        @JavascriptInterface
        fun getServerEndpointsNative(): String = endpointRepo.load().toJson().toString()

        @JavascriptInterface
        fun setClockSyncEnabledNative(enabled: Boolean): Boolean {
            endpointRepo.setClockSyncEnabled(enabled)
            return true
        }

        @JavascriptInterface
        fun pingServerNative() {
            ioExecutor.execute {
                val ep = endpointRepo.load()
                val res = httpClient.calibrateServerClock(ep)
                if (res.success && res.serverDateEpochMs > 0L) {
                    endpointRepo.updateClockSkew(res.clockSkewMs, res.clockUncertaintyMs, res.syncedAt)
                }
                evalJs("onServerPingResult", res.toJson().toString())
            }
        }

        @JavascriptInterface
        fun saveAccountCredentialsNative(accountId: String, userId: String, userPw: String): Boolean {
            if (accountId.isBlank() || userId.isBlank()) return false
            vault.saveCredentials(accountId = accountId, userId = userId, userPw = userPw.ifBlank { null })
            return true
        }

        @JavascriptInterface
        fun getAllAccountStatusesNative(accountIdsJson: String): String {
            val arr = runCatching { JSONArray(accountIdsJson) }.getOrNull() ?: JSONArray()
            val out = JSONObject()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "")
                if (id.isNotBlank()) out.put(id, vault.getStatus(id).toJson())
            }
            return out.toString()
        }

        @JavascriptInterface
        fun deleteAccountCredentialsNative(accountId: String): Boolean =
            vault.deleteCredentials(accountId)

        @JavascriptInterface
        fun syncRegisteredAccountsSnapshotNative(accountsJson: String): Boolean {
            DobongReservationService.getPrefs(this@MainActivity).edit()
                .putString(DobongReservationService.KEY_REGISTERED_ACCOUNTS_JSON, accountsJson)
                .apply()
            return true
        }

        @JavascriptInterface
        fun loginNative(accountId: String, userId: String, userPw: String) {
            ioExecutor.execute {
                val effectivePw = userPw.ifBlank { vault.getCredentials(accountId)?.userPw.orEmpty() }
                val res = httpClient.login(endpointRepo.load(), userId, effectivePw)
                if (res.success) {
                    vault.saveCredentials(
                        accountId = accountId,
                        userId = userId,
                        userPw = effectivePw.ifBlank { null },
                        phpsessid = res.phpsessid,
                        memberFieldsJson = res.memberFieldsJson()
                    )
                }
                val payload = res.toJson().apply {
                    put("accountId", accountId)
                    put("userId", userId)
                    put("status", vault.getStatus(accountId).toJson())
                }.toString()
                evalJs("onLoginResult", payload)
            }
        }

        @JavascriptInterface
        fun verifySessionNative(accountId: String) {
            ioExecutor.execute {
                val creds = vault.getCredentials(accountId)
                val res = if (creds == null || creds.phpsessid.isBlank()) {
                    SessionIntegrityResult("EXPIRED", "저장된 세션 없음")
                } else {
                    httpClient.verifySessionIntegrity(endpointRepo.load(), creds.phpsessid)
                }
                if (res.state == "OK" && res.memberFields.isNotEmpty()) {
                    vault.updateSession(accountId, creds!!.phpsessid, JSONObject(res.memberFields).toString())
                }
                evalJs("onSessionVerifyResult", res.toJson().apply {
                    put("accountId", accountId)
                    put("status", vault.getStatus(accountId).toJson())
                }.toString())
            }
        }

        @JavascriptInterface
        fun preWarmAllSessionsNative(tasksJson: String, accountsJson: String) {
            ioExecutor.execute {
                val runner = ReservationBatchRunner(httpClient, vault)
                val summary = runner.preWarmSessionsAndSync(tasksJson, accountsJson, endpointRepo.load())
                val json = summary.toJson().toString()
                DobongReservationService.getPrefs(this@MainActivity).edit()
                    .putString(DobongReservationService.KEY_LAST_PREWARM_SYNC_JSON, json)
                    .apply()
                evalJs("onPreWarmCompleted", json)
            }
        }

        @JavascriptInterface
        fun fetchCalendarMonthNative(requestId: String, accountId: String, cId: String, yearMonth: String) {
            ioExecutor.execute {
                val php = vault.getCredentials(accountId)?.phpsessid.orEmpty()
                val res = httpClient.fetchCalendarState(endpointRepo.load(), cId, yearMonth, php)
                evalJs("onCalendarMonthResult", requestId, res.toJson().toString())
            }
        }

        @JavascriptInterface
        fun fetchDaySlotsNative(requestId: String, accountId: String, cId: String, dateStr: String) {
            ioExecutor.execute {
                val php = vault.getCredentials(accountId)?.phpsessid.orEmpty()
                val openDay = DobongFacilities.byId(cId).openStartDay
                val res = httpClient.fetchDaySlotAvailability(endpointRepo.load(), cId, dateStr, openDay, php)
                evalJs("onDaySlotsResult", requestId, res.toJson().toString())
            }
        }

        @JavascriptInterface
        fun fetchReservationsNative(accountId: String, includeHistory: Boolean) {
            ioExecutor.execute {
                val creds = vault.getCredentials(accountId)
                var php = creds?.phpsessid.orEmpty()
                if (php.isBlank() && creds != null && creds.userPw.isNotBlank() && creds.userId.isNotBlank()) {
                    val lr = httpClient.login(endpointRepo.load(), creds.userId, creds.userPw)
                    if (lr.success) {
                        php = lr.phpsessid
                        vault.updateSession(accountId, php, lr.memberFieldsJson())
                    }
                }
                val res = httpClient.fetchReservations(endpointRepo.load(), php, includeHistory)
                evalJs("onReservationsResult", res.toJson().apply { put("accountId", accountId) }.toString())
            }
        }

        @JavascriptInterface
        fun setAgentSwarmConfigNative(configJson: String): Boolean {
            val normalized = AgentSwarmConfig.fromJson(configJson).toJson().toString()
            DobongReservationService.getPrefs(this@MainActivity).edit()
                .putString(DobongReservationService.KEY_SWARM_CONFIG_JSON, normalized)
                .apply()
            return true
        }

        @JavascriptInterface
        fun getAgentSwarmConfigNative(): String {
            val raw = DobongReservationService.getPrefs(this@MainActivity)
                .getString(DobongReservationService.KEY_SWARM_CONFIG_JSON, "")
            return AgentSwarmConfig.fromJson(raw).toJson().toString()
        }

        @JavascriptInterface
        fun setDiscordWebhookNative(url: String): Boolean {
            val trimmed = url.trim()
            if (trimmed.isNotEmpty() && !ServerEndpointConfig.isAllowedDiscordWebhook(trimmed)) {
                return false
            }
            DobongReservationService.getPrefs(this@MainActivity).edit()
                .putString(DobongReservationService.KEY_DISCORD_WEBHOOK_URL, trimmed)
                .apply()
            return true
        }

        @JavascriptInterface
        fun getDiscordWebhookNative(): String =
            DobongReservationService.getPrefs(this@MainActivity)
                .getString(DobongReservationService.KEY_DISCORD_WEBHOOK_URL, "") ?: ""

        @JavascriptInterface
        fun testDiscordWebhookNative(url: String) {
            ioExecutor.execute {
                val (ok, msg) = httpClient.sendDiscordWebhook(url, "✅ **도봉 테코** 웹훅 알림 연결 테스트 성공!")
                evalJs("onWebhookTestResult", ok, msg)
            }
        }

        @JavascriptInterface
        fun runBatchNative(batchId: String, tasksJson: String, retryCount: Int, isDryRun: Boolean) {
            val cancelFlag = AtomicBoolean(false)
            activeBatchCancelFlags[batchId] = cancelFlag
            val prefs = DobongReservationService.getPrefs(this@MainActivity)
            val swarmCfg = AgentSwarmConfig.fromJson(prefs.getString(DobongReservationService.KEY_SWARM_CONFIG_JSON, ""))
            ioExecutor.execute {
                val journalStore = ExecutionJournal.PrefsJournalStore(prefs)
                try {
                    ExecutionJournal.beginRun(journalStore, batchId, "FOREGROUND", tasksJson, isDryRun)
                    val runner = ReservationBatchRunner(httpClient, vault)
                    val out = runner.runBatch(
                        tasksJson = tasksJson,
                        retryCount = retryCount,
                        initialEndpoints = endpointRepo.load(),
                        agentConfig = swarmCfg,
                        isDryRun = isDryRun,
                        cancelFlag = cancelFlag,
                        onProgress = { snap -> evalJs("onSwarmProgress", batchId, snap.toJson().toString()) }
                    )
                    ExecutionJournal.finishRun(journalStore, batchId)
                    prefs.edit().putString(DobongReservationService.KEY_LAST_EXECUTION_REPORT_JSON, out.reportJson).apply()
                    evalJs("onBatchReport", out.reportJson)
                } catch (e: Exception) {
                    ExecutionJournal.finishRun(journalStore, batchId)
                    val err = JSONObject().apply {
                        put("isDryRun", isDryRun)
                        put("formattedTime", KstClock.formatTimestamp())
                        put("totalTargets", 0)
                        put("successCount", 0)
                        put("failCount", 1)
                        put("error", e.message ?: e.javaClass.simpleName)
                        put("items", JSONArray())
                    }.toString()
                    evalJs("onBatchReport", err)
                } finally {
                    activeBatchCancelFlags.remove(batchId)
                }
            }
        }

        @JavascriptInterface
        fun cancelBatchNative(batchId: String): Boolean {
            activeBatchCancelFlags[batchId]?.set(true)
            return true
        }

        @JavascriptInterface
        fun scheduleReservationNative(rawTargetMs: Long, tasksJson: String, retryCount: Int, isDryRun: Boolean): String {
            val adjusted = DobongReservationService.schedule(this@MainActivity, rawTargetMs, tasksJson, retryCount, isDryRun)
            return JSONObject().apply {
                put("scheduled", true)
                put("rawTargetMs", rawTargetMs)
                put("adjustedTargetMs", adjusted)
                put("isDryRun", isDryRun)
            }.toString()
        }

        @JavascriptInterface
        fun cancelScheduleNative(): Boolean {
            DobongReservationService.cancelSchedule(this@MainActivity)
            return true
        }

        @JavascriptInterface
        fun getSchedulerStatusNative(): String {
            val prefs = DobongReservationService.getPrefs(this@MainActivity)
            return JSONObject().apply {
                put("isScheduled", prefs.getBoolean(DobongReservationService.KEY_IS_SCHEDULED, false))
                put("targetTimestamp", prefs.getLong(DobongReservationService.KEY_TARGET_TIMESTAMP, 0L))
                put("rawTargetTimestamp", prefs.getLong(DobongReservationService.KEY_RAW_TARGET_TIMESTAMP, 0L))
                put("isDryRun", prefs.getBoolean(DobongReservationService.KEY_SCHEDULE_DRY_RUN, true))
                put("retryCount", prefs.getInt(DobongReservationService.KEY_RETRY_COUNT, 6))
            }.toString()
        }

        @JavascriptInterface
        fun getRuntimePolicyDiagnosticsNative(): String =
            AndroidRuntimePolicy.inspect(this@MainActivity, DobongReservationService.getPrefs(this@MainActivity))
                .toJson().toString()

        @JavascriptInterface
        fun clearPolicyErrorNative(): Boolean {
            AndroidRuntimePolicy.clearPolicyError(DobongReservationService.getPrefs(this@MainActivity))
            return true
        }

        @JavascriptInterface
        fun requestBatteryOptimizationNative(): Boolean = runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            } else {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            true
        }.getOrDefault(false)

        @JavascriptInterface
        fun requestExactAlarmPermissionNative(): Boolean = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
            true
        }.getOrDefault(false)

        @JavascriptInterface
        fun requestNotificationPermissionNative(): Boolean = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1201)
            } else {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
                startActivity(intent)
            }
            true
        }.getOrDefault(false)

        @JavascriptInterface
        fun saveFileNative(fileName: String, content: String, mimeType: String): Boolean {
            val safeName = FileSafety.sanitizeFileName(fileName, ".json", "dobong_teco_backup")
            val bytes = content.toByteArray(StandardCharsets.UTF_8)
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/json" })
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                } else {
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    dir.mkdirs()
                    FileSafety.resolveWithinDirectory(dir, safeName, ".json").writeBytes(bytes)
                }
                runOnUiThread { Toast.makeText(this@MainActivity, "저장됨: $safeName", Toast.LENGTH_SHORT).show() }
                true
            }.getOrDefault(false)
        }
    }

    companion object {
        const val APP_ASSET_URL = "https://appassets.androidplatform.net/assets/tool.html"
        const val KEY_UI_DARK_THEME = "key_ui_dark_theme"

        @Volatile
        private var instanceRef: WeakReference<MainActivity>? = null

        fun notifyPreWarmSyncCompleted(summaryJson: String) {
            instanceRef?.get()?.evalJs("onPreWarmCompleted", summaryJson)
        }

        fun notifyScheduledTargetRecalibrated(adjustedTargetMs: Long) {
            instanceRef?.get()?.evalJs("onTargetRecalibrated", adjustedTargetMs)
        }

        fun notifyScheduledBatchCompleted(reportJson: String) {
            instanceRef?.get()?.evalJs("onBatchReport", reportJson)
        }
    }
}
