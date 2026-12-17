package com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import org.json.JSONObject
import java.io.File

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_ONBOARDING = "canvas_field_onboarding"
        private const val KEY_CORE_PROMPTED = "core_prompted"
        private const val KEY_BG_PROMPTED = "bg_prompted"
        private const val KEY_BATTERY_PROMPTED = "battery_prompted"
    }

    private lateinit var webView: WebView
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null
    private var pendingStartConfigJson: String? = null
    private var statusReceiverRegistered = false
    private var startupOnboardingActive = false
    private var pendingAfterGpsResolution: (() -> Unit)? = null

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            notifyWebBridgeStatusChanged()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true || hasFineLocation()
        val coarseGranted = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasCoarseLocation()
        if ((fineGranted || coarseGranted) && pendingStartConfigJson != null) {
            val cfg = pendingStartConfigJson!!
            pendingStartConfigJson = null
            startForegroundLocationFromConfig(cfg)
        }
        if (startupOnboardingActive) {
            continueStartupPermissionChain(forcePrompts = false)
        } else if (fineGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocation()) {
            promptBackgroundLocationWithDialog(force = true, onDone = null)
        }
        notifyWebBridgeStatusChanged()
    }

    private val bgLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        notifyWebBridgeStatusChanged()
        if (startupOnboardingActive) {
            continueAfterBackgroundStep(forceBatteryPrompt = false)
        }
    }

    private val gpsResolutionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { _ ->
        notifyWebBridgeStatusChanged()
        val next = pendingAfterGpsResolution
        pendingAfterGpsResolution = null
        next?.invoke()
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileUploadCallback
        fileUploadCallback = null
        if (callback == null) return@registerForActivityResult

        val uris: Array<Uri>? = when {
            result.resultCode != Activity.RESULT_OK -> null
            result.data?.data != null -> arrayOf(result.data!!.data!!)
            result.data?.clipData != null -> {
                val clip = result.data!!.clipData!!
                Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
            }
            pendingCameraUri != null -> arrayOf(pendingCameraUri!!)
            else -> null
        }
        pendingCameraUri = null
        callback.onReceiveValue(uris)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = Color.parseColor("#064E3B")
            window.navigationBarColor = Color.parseColor("#0F172A")
        }
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#064E3B"))
        }

        val topInsetSpacer = View(this).apply {
            setBackgroundColor(Color.parseColor("#064E3B"))
        }
        val bottomInsetSpacer = View(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        webView = WebView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = true
        }

        rootLayout.addView(
            topInsetSpacer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0)
        )
        rootLayout.addView(
            webView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        rootLayout.addView(
            bottomInsetSpacer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0)
        )

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, windowInsets ->
            val sysBars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())

            val topLp = topInsetSpacer.layoutParams
            if (topLp.height != sysBars.top) {
                topLp.height = sysBars.top
                topInsetSpacer.layoutParams = topLp
            }

            val bottomHeight = maxOf(sysBars.bottom, ime.bottom)
            val bottomLp = bottomInsetSpacer.layoutParams
            if (bottomLp.height != bottomHeight) {
                bottomLp.height = bottomHeight
                bottomInsetSpacer.layoutParams = bottomLp
            }

            v.setPadding(sysBars.left, 0, sysBars.right, 0)
            WindowInsetsCompat.CONSUMED
        }

        setContentView(rootLayout)
        ViewCompat.requestApplyInsets(rootLayout)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            allowFileAccess = false
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = "$userAgentString CanvasFieldAndroid/${BuildConfig.VERSION_NAME}"
        }

        webView.addJavascriptInterface(CanvasAndroidBridge(), "CanvasAndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: ""
                if (scheme == "tel" || scheme == "mailto" || scheme == "whatsapp" || scheme == "geo") {
                    openSystemIntent(uri)
                    return true
                }
                val host = uri.host?.lowercase() ?: ""
                if (host.contains("maps.google.") || host == "maps.app.goo.gl" || host.contains("wa.me")) {
                    openSystemIntent(uri)
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    val html = """
                        <html><body style="font-family:sans-serif;padding:32px;text-align:center;color:#0f172a;background:#f8fafc;">
                        <h2 style="color:#065f46;">Connection Interrupted</h2>
                        <p style="font-size:14px;color:#475569;">Please check your mobile data or Wi-Fi connection and tap Retry. Background GPS stays active.</p>
                        <button onclick="window.location.href='${BuildConfig.PORTAL_URL}'"
                          style="margin-top:16px;padding:12px 24px;border:none;border-radius:10px;background:#065f46;color:#fff;font-size:15px;font-weight:600;">
                          Retry Connection
                        </button>
                        </body></html>
                    """.trimIndent()
                    view?.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                val expectedOrigin = Uri.parse(BuildConfig.API_ORIGIN).host
                val reqHost = origin?.let { Uri.parse(it).host }
                val trusted = expectedOrigin != null && expectedOrigin.equals(reqHost, ignoreCase = true)
                callback?.invoke(origin, trusted, false)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback

                val galleryIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                }

                val extraIntents = mutableListOf<Intent>()
                if (hasCameraPermission()) {
                    try {
                        val camDir = File(cacheDir, "camera").apply { mkdirs() }
                        val photoFile = File(camDir, "capture_${System.currentTimeMillis()}.jpg")
                        val photoUri = FileProvider.getUriForFile(
                            this@MainActivity,
                            "${BuildConfig.APPLICATION_ID}.fileprovider",
                            photoFile
                        )
                        pendingCameraUri = photoUri
                        val camIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                            putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        }
                        extraIntents.add(camIntent)
                    } catch (_: Exception) {
                        pendingCameraUri = null
                    }
                } else {
                    pendingCameraUri = null
                }

                val chooser = Intent(Intent.ACTION_CHOOSER).apply {
                    putExtra(Intent.EXTRA_INTENT, galleryIntent)
                    putExtra(Intent.EXTRA_TITLE, "Attach Photo or Document")
                    if (extraIntents.isNotEmpty()) {
                        putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toTypedArray())
                    }
                }
                fileChooserLauncher.launch(chooser)
                return true
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    moveTaskToBack(true)
                }
            }
        })

        // Recover service immediately if an active duty session was interrupted
        if (TrackingDiagnosticsStore.isTrackingDesired(this) && !FieldLocationService.isRunning) {
            ServiceRecoveryReceiver.tryStartService(this, "activity_resume")
        }

        webView.loadUrl(BuildConfig.PORTAL_URL)

        // Ask required GPS, Background Location, Notification, Camera, and Battery permissions right on first launch
        rootLayout.post {
            maybeRunFirstLaunchPermissionFlow()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!statusReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                statusReceiver,
                IntentFilter(FieldLocationService.ACTION_STATUS_UPDATED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            statusReceiverRegistered = true
        }
    }

    override fun onResume() {
        super.onResume()
        notifyWebBridgeStatusChanged()
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        if (statusReceiverRegistered) {
            try {
                unregisterReceiver(statusReceiver)
            } catch (_: Exception) {}
            statusReceiverRegistered = false
        }
        super.onStop()
    }

    private fun openSystemIntent(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {}
    }

    private fun hasFineLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasCoarseLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasBackgroundLocation(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else true

    private fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun onboardingPrefs() = getSharedPreferences(PREFS_ONBOARDING, Context.MODE_PRIVATE)

    private fun maybeRunFirstLaunchPermissionFlow() {
        if (isFinishing || isDestroyed) return
        val prefs = onboardingPrefs()
        val firstRun = !prefs.getBoolean(KEY_CORE_PROMPTED, false)
        val missingLocation = !hasFineLocation() && !hasCoarseLocation()

        if (firstRun) {
            prefs.edit().putBoolean(KEY_CORE_PROMPTED, true).apply()
            runFullPermissionOnboarding(forcePrompts = false)
            return
        }

        // If location permission is still missing on subsequent opens, prompt directly in-app
        if (missingLocation) {
            requestCorePermissions(includeCamera = false)
        } else if (!OemOptimizationHelper.isGpsProviderEnabled(this) && TrackingDiagnosticsStore.isTrackingDesired(this)) {
            ensureDeviceGpsEnabled(fallbackToSettings = false, onComplete = null)
        }
    }

    private fun runFullPermissionOnboarding(forcePrompts: Boolean) {
        if (isFinishing || isDestroyed) return
        val toRequest = mutableListOf<String>()
        if (!hasFineLocation()) toRequest.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!hasCoarseLocation()) toRequest.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!hasCameraPermission()) toRequest.add(Manifest.permission.CAMERA)

        startupOnboardingActive = true
        if (toRequest.isNotEmpty()) {
            permissionLauncher.launch(toRequest.toTypedArray())
        } else {
            continueStartupPermissionChain(forcePrompts = forcePrompts)
        }
    }

    private fun continueStartupPermissionChain(forcePrompts: Boolean) {
        if ((hasFineLocation() || hasCoarseLocation()) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocation()) {
            val prefs = onboardingPrefs()
            val alreadyPrompted = prefs.getBoolean(KEY_BG_PROMPTED, false)
            if (forcePrompts || !alreadyPrompted) {
                prefs.edit().putBoolean(KEY_BG_PROMPTED, true).apply()
                promptBackgroundLocationWithDialog(force = true) {
                    continueAfterBackgroundStep(forceBatteryPrompt = forcePrompts)
                }
                return
            }
        }
        continueAfterBackgroundStep(forceBatteryPrompt = forcePrompts)
    }

    private fun continueAfterBackgroundStep(forceBatteryPrompt: Boolean) {
        ensureDeviceGpsEnabled(fallbackToSettings = false) {
            val needsBattery = !isIgnoringBatteryOptimizations()
            val prefs = onboardingPrefs()
            val batteryPrompted = prefs.getBoolean(KEY_BATTERY_PROMPTED, false)
            startupOnboardingActive = false
            if (needsBattery && (forceBatteryPrompt || !batteryPrompted)) {
                prefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
                openBatteryOptimizationPrompt()
            }
            notifyWebBridgeStatusChanged()
        }
    }

    private fun promptBackgroundLocationWithDialog(force: Boolean, onDone: (() -> Unit)?) {
        if (isFinishing || isDestroyed) {
            onDone?.invoke()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || hasBackgroundLocation()) {
            onDone?.invoke()
            return
        }
        if (!force && onboardingPrefs().getBoolean(KEY_BG_PROMPTED, false)) {
            onDone?.invoke()
            return
        }

        val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "For continuous field GPS tracking when your phone is locked or minimized, choose 'Allow all the time' on the next prompt."
        } else {
            "Please allow background location ('Allow all the time') so live field GPS continues working when your screen is locked."
        }

        val msgText: CharSequence = message
        val dialog = AlertDialog.Builder(this)
            .setTitle("Allow All-Time GPS Access")
            .setMessage(msgText)
            .setPositiveButton("Allow Now") { dialogInterface: android.content.DialogInterface, i: Int ->
                bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
            .setNegativeButton("Not Now") { dialogInterface: android.content.DialogInterface, i: Int ->
                onDone?.invoke()
            }
            .create()
        dialog.setOnCancelListener {
            onDone?.invoke()
        }
        dialog.show()
    }

    private fun ensureDeviceGpsEnabled(fallbackToSettings: Boolean, onComplete: (() -> Unit)?) {
        val locationReq = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 15_000L).build()
        val settingsReq = LocationSettingsRequest.Builder()
            .addLocationRequest(locationReq)
            .setAlwaysShow(true)
            .build()

        LocationServices.getSettingsClient(this)
            .checkLocationSettings(settingsReq)
            .addOnSuccessListener {
                notifyWebBridgeStatusChanged()
                onComplete?.invoke()
            }
            .addOnFailureListener { ex ->
                if (ex is ResolvableApiException) {
                    try {
                        pendingAfterGpsResolution = onComplete
                        gpsResolutionLauncher.launch(
                            IntentSenderRequest.Builder(ex.resolution).build()
                        )
                        return@addOnFailureListener
                    } catch (_: Exception) {
                        pendingAfterGpsResolution = null
                    }
                }
                if (fallbackToSettings) {
                    OemOptimizationHelper.openLocationSourceSettings(this)
                }
                onComplete?.invoke()
            }
    }

    private fun openBatteryOptimizationPrompt() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {}
        }
    }

    private fun requestCorePermissions(includeCamera: Boolean = false) {
        val toRequest = mutableListOf<String>()
        if (!hasFineLocation()) toRequest.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!hasCoarseLocation()) toRequest.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (includeCamera && !hasCameraPermission()) {
            toRequest.add(Manifest.permission.CAMERA)
        }
        if (toRequest.isNotEmpty()) {
            permissionLauncher.launch(toRequest.toTypedArray())
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocation()) {
            promptBackgroundLocationWithDialog(force = true, onDone = null)
        } else if (!OemOptimizationHelper.isGpsProviderEnabled(this)) {
            ensureDeviceGpsEnabled(fallbackToSettings = true, onComplete = null)
        }
    }

    private fun startForegroundLocationFromConfig(configJson: String): Boolean {
        return try {
            val obj = JSONObject(configJson)
            val apiOrigin = obj.optString("apiOrigin", BuildConfig.API_ORIGIN).ifBlank { BuildConfig.API_ORIGIN }
            val businessId = obj.optString("businessId", BuildConfig.BUSINESS_ID).ifBlank { BuildConfig.BUSINESS_ID }
            val businessName = obj.optString("businessName", BuildConfig.BUSINESS_NAME).ifBlank { BuildConfig.BUSINESS_NAME }
            val visitorName = obj.optString("visitorName", "Field Visitor").ifBlank { "Field Visitor" }
            val sessionToken = obj.optString("sessionToken", "")
            if (sessionToken.isBlank()) return false

            getSharedPreferences(FieldLocationService.PREFS_SESSION, Context.MODE_PRIVATE)
                .edit()
                .putString(FieldLocationService.EXTRA_API_ORIGIN, apiOrigin)
                .putString(FieldLocationService.EXTRA_BUSINESS_ID, businessId)
                .putString(FieldLocationService.EXTRA_BUSINESS_NAME, businessName)
                .putString(FieldLocationService.EXTRA_VISITOR_NAME, visitorName)
                .putString(FieldLocationService.EXTRA_SESSION_TOKEN, sessionToken)
                .commit()

            if (!hasFineLocation() && !hasCoarseLocation()) {
                pendingStartConfigJson = configJson
                requestCorePermissions(includeCamera = false)
                return false
            }

            TrackingDiagnosticsStore.setTrackingDesired(this, true)
            val intent = Intent(this, FieldLocationService::class.java).apply {
                action = FieldLocationService.ACTION_START
                putExtra(FieldLocationService.EXTRA_API_ORIGIN, apiOrigin)
                putExtra(FieldLocationService.EXTRA_BUSINESS_ID, businessId)
                putExtra(FieldLocationService.EXTRA_BUSINESS_NAME, businessName)
                putExtra(FieldLocationService.EXTRA_VISITOR_NAME, visitorName)
                putExtra(FieldLocationService.EXTRA_SESSION_TOKEN, sessionToken)
            }
            ContextCompat.startForegroundService(this, intent)
            notifyWebBridgeStatusChanged()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun notifyWebBridgeStatusChanged() {
        runOnUiThread {
            if (::webView.isInitialized) {
                webView.evaluateJavascript(
                    "window.dispatchEvent(new CustomEvent('canvas-native-status-changed'));",
                    null
                )
            }
        }
    }

    private fun buildDiagnosticsPayload(): JSONObject {
        val queue = OfflinePingQueue(this)
        val diag = TrackingDiagnosticsStore.readSnapshot(this)
        return diag.apply {
            put("isNativeApp", true)
            put("versionName", BuildConfig.VERSION_NAME)
            put("versionCode", BuildConfig.VERSION_CODE)
            put("isTracking", FieldLocationService.isRunning)
            put("hasFineLocation", hasFineLocation())
            put("hasCoarseLocation", hasCoarseLocation())
            put("hasBackgroundLocation", hasBackgroundLocation())
            put("hasNotificationPermission", hasNotificationPermission())
            put("hasCameraPermission", hasCameraPermission())
            put("batteryOptimizationIgnored", isIgnoringBatteryOptimizations())
            put("isGpsProviderEnabled", OemOptimizationHelper.isGpsProviderEnabled(this@MainActivity))
            put("isNetworkConnected", OemOptimizationHelper.isNetworkConnected(this@MainActivity))
            put("bufferedPings", queue.size())
            put("oldestBufferedAt", queue.oldestCapturedAt() ?: JSONObject.NULL)
            put("lastPingAt", FieldLocationService.lastPingIso ?: opt("lastUploadAt") ?: JSONObject.NULL)
            put("lastAccuracy", FieldLocationService.lastPingAccuracy ?: opt("lastGpsAccuracy") ?: JSONObject.NULL)
            OemOptimizationHelper.appendDeviceInfo(this)
        }
    }

    inner class CanvasAndroidBridge {
        @JavascriptInterface
        fun isNativeApp(): Boolean = true

        @JavascriptInterface
        fun getAppVersion(): String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

        @JavascriptInterface
        fun getNativeStatusJson(): String = buildDiagnosticsPayload().toString()

        @JavascriptInterface
        fun getDiagnosticsJson(): String = buildDiagnosticsPayload().toString()

        @JavascriptInterface
        fun startDutyTracking(configJson: String): Boolean {
            var started = false
            runOnUiThread {
                started = startForegroundLocationFromConfig(configJson)
            }
            return started || FieldLocationService.isRunning
        }

        @JavascriptInterface
        fun stopDutyTracking(): Boolean {
            runOnUiThread {
                pendingStartConfigJson = null
                TrackingDiagnosticsStore.resetSessionCounters(this@MainActivity)
                GpsWatchdogWorker.cancel(this@MainActivity)
                val intent = Intent(this@MainActivity, FieldLocationService::class.java).apply {
                    action = FieldLocationService.ACTION_STOP
                }
                startService(intent)
                notifyWebBridgeStatusChanged()
            }
            return true
        }

        @JavascriptInterface
        fun restartDutyTracking(): Boolean {
            runOnUiThread {
                if (TrackingDiagnosticsStore.isTrackingDesired(this@MainActivity)) {
                    ServiceRecoveryReceiver.tryStartService(this@MainActivity, "manual_restart")
                    notifyWebBridgeStatusChanged()
                }
            }
            return true
        }

        @JavascriptInterface
        fun flushOfflineQueueNow(): Boolean {
            runOnUiThread {
                if (FieldLocationService.isRunning) {
                    val intent = Intent(this@MainActivity, FieldLocationService::class.java).apply {
                        action = FieldLocationService.ACTION_FLUSH
                    }
                    startService(intent)
                }
            }
            return true
        }

        @JavascriptInterface
        fun requestLocationPermissions() {
            runOnUiThread { requestCorePermissions(includeCamera = false) }
        }

        @JavascriptInterface
        fun requestAllPermissions() {
            runOnUiThread { runFullPermissionOnboarding(forcePrompts = true) }
        }

        @JavascriptInterface
        fun ensureDeviceGpsEnabled() {
            runOnUiThread { ensureDeviceGpsEnabled(fallbackToSettings = true, onComplete = null) }
        }

        @JavascriptInterface
        fun requestBatteryOptimizationExemption() {
            runOnUiThread { openBatteryOptimizationPrompt() }
        }

        @JavascriptInterface
        fun openOemBatterySettings(): Boolean {
            var opened = false
            runOnUiThread {
                opened = OemOptimizationHelper.openOemBackgroundSettings(this@MainActivity)
            }
            return opened
        }

        @JavascriptInterface
        fun openAppSettings(): Boolean {
            var opened = false
            runOnUiThread {
                opened = OemOptimizationHelper.openAppDetailsSettings(this@MainActivity)
            }
            return opened
        }

        @JavascriptInterface
        fun openLocationSourceSettings(): Boolean {
            var opened = false
            runOnUiThread {
                opened = OemOptimizationHelper.openLocationSourceSettings(this@MainActivity)
            }
            return opened
        }

        @JavascriptInterface
        fun openExternalUrl(url: String) {
            runOnUiThread {
                try {
                    openSystemIntent(Uri.parse(url))
                } catch (_: Exception) {}
            }
        }
    }
}
