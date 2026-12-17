package com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class FieldLocationService : Service() {

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var offlineQueue: OfflinePingQueue
    private var networkExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallbackRegistered = false

    private var apiBaseUrl: String = BuildConfig.API_ORIGIN
    private var businessId: String = BuildConfig.BUSINESS_ID
    private var businessName: String = BuildConfig.BUSINESS_NAME
    private var visitorName: String = "Field Visitor"
    private var sessionToken: String = ""
    private var lastSentAtMs: Long = 0L
    private var lastGpsCallbackMs: Long = 0L
    private var lastSentLocation: Location? = null

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            lastGpsCallbackMs = System.currentTimeMillis()
            handleIncomingLocation(loc, forceCapture = false)
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (isRunning && offlineQueue.size() > 0 && sessionToken.isNotBlank()) {
                runOnNetworkExecutor {
                    flushQueueOnly()
                }
            }
        }
    }

    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            val elapsedSinceFix = System.currentTimeMillis() - lastGpsCallbackMs
            if (lastGpsCallbackMs == 0L || elapsedSinceFix >= 40_000L) {
                pollSingleFixFallback()
            }
            mainHandler.postDelayed(this, 45_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        offlineQueue = OfflinePingQueue(this)
        createNotificationChannel()
        registerNetworkObserver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_RESTART
        if (action == ACTION_STOP) {
            clearStoredSession()
            TrackingDiagnosticsStore.resetSessionCounters(this)
            GpsWatchdogWorker.cancel(this)
            stopTrackingAndSelf()
            return START_NOT_STICKY
        }

        val prefs = getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE)
        apiBaseUrl = (intent?.getStringExtra(EXTRA_API_ORIGIN) ?: prefs.getString(EXTRA_API_ORIGIN, BuildConfig.API_ORIGIN) ?: BuildConfig.API_ORIGIN).trimEnd('/')
        businessId = intent?.getStringExtra(EXTRA_BUSINESS_ID) ?: prefs.getString(EXTRA_BUSINESS_ID, BuildConfig.BUSINESS_ID) ?: BuildConfig.BUSINESS_ID
        businessName = intent?.getStringExtra(EXTRA_BUSINESS_NAME) ?: prefs.getString(EXTRA_BUSINESS_NAME, BuildConfig.BUSINESS_NAME) ?: BuildConfig.BUSINESS_NAME
        visitorName = intent?.getStringExtra(EXTRA_VISITOR_NAME) ?: prefs.getString(EXTRA_VISITOR_NAME, "Field Visitor") ?: "Field Visitor"
        sessionToken = intent?.getStringExtra(EXTRA_SESSION_TOKEN) ?: prefs.getString(EXTRA_SESSION_TOKEN, "") ?: ""

        if (sessionToken.isBlank() || businessId.isBlank()) {
            stopTrackingAndSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_START) {
            prefs.edit()
                .putString(EXTRA_API_ORIGIN, apiBaseUrl)
                .putString(EXTRA_BUSINESS_ID, businessId)
                .putString(EXTRA_BUSINESS_NAME, businessName)
                .putString(EXTRA_VISITOR_NAME, visitorName)
                .putString(EXTRA_SESSION_TOKEN, sessionToken)
                .apply()
        }

        val hasFine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            stopTrackingAndSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_FLUSH && isRunning) {
            runOnNetworkExecutor {
                flushQueueOnly()
            }
            return START_STICKY
        }

        val notification = buildNotification(buildNotificationSubtitle())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val wasAlreadyRunning = isRunning
        isRunning = true
        TrackingDiagnosticsStore.recordServiceStarted(
            this,
            isoNow(),
            isRestart = !wasAlreadyRunning && action == ACTION_RESTART
        )
        GpsWatchdogWorker.schedule(this)

        if (!wasAlreadyRunning || action == ACTION_START) {
            startLocationUpdates()
            pollSingleFixFallback()
            mainHandler.removeCallbacks(heartbeatRunnable)
            mainHandler.postDelayed(heartbeatRunnable, 45_000L)
        }

        if (offlineQueue.size() > 0 && OemOptimizationHelper.isNetworkConnected(this)) {
            runOnNetworkExecutor { flushQueueOnly() }
        }

        notifyStatusUpdated()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (TrackingDiagnosticsStore.isTrackingDesired(this) && sessionToken.isNotBlank()) {
            scheduleRecoveryAlarm()
            GpsWatchdogWorker.schedule(this)
        }
    }

    private fun scheduleRecoveryAlarm() {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val recoverIntent = Intent(this, ServiceRecoveryReceiver::class.java).apply {
                action = ServiceRecoveryReceiver.ACTION_RECOVER_GPS
            }
            val pending = PendingIntent.getBroadcast(
                this,
                4409,
                recoverIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = SystemClock.elapsedRealtime() + 1_500L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
        } catch (_: Exception) {}
    }

    private fun registerNetworkObserver() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            connectivityManager = cm
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(networkCallback)
            } else {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, networkCallback)
            }
            networkCallbackRegistered = true
        } catch (_: Exception) {
            networkCallbackRegistered = false
        }
    }

    private fun acquireTimedUploadWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:CanvasFieldUploadLock")
                wakeLock?.setReferenceCounted(false)
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(15_000L)
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLockSafely() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
    }

    private fun runOnNetworkExecutor(block: () -> Unit) {
        try {
            if (networkExecutor.isShutdown) {
                networkExecutor = Executors.newSingleThreadExecutor()
            }
            networkExecutor.execute(block)
        } catch (_: Exception) {}
    }

    private fun startLocationUpdates() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L)
            .setMinUpdateIntervalMillis(5_000L)
            .setMaxUpdateDelayMillis(15_000L)
            .setMinUpdateDistanceMeters(8f)
            .build()

        try {
            fusedClient.removeLocationUpdates(locationCallback)
            fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        } catch (_: SecurityException) {
            stopTrackingAndSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private fun pollSingleFixFallback() {
        val hasFine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        try {
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        lastGpsCallbackMs = System.currentTimeMillis()
                        handleIncomingLocation(loc, forceCapture = true)
                    } else {
                        tryLastKnownLocationFallback()
                    }
                }
                .addOnFailureListener {
                    tryLastKnownLocationFallback()
                }
        } catch (_: Exception) {
            tryLastKnownLocationFallback()
        }
    }

    @SuppressLint("MissingPermission")
    private fun tryLastKnownLocationFallback() {
        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val now = System.currentTimeMillis()
            val gpsLoc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.takeIf {
                (now - it.time) <= 60_000L && (!it.hasAccuracy() || it.accuracy <= 85f)
            }
            val netLoc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.takeIf {
                (now - it.time) <= 45_000L && it.hasAccuracy() && it.accuracy <= 55f
            }
            val chosen = when {
                gpsLoc != null && (!gpsLoc.hasAccuracy() || gpsLoc.accuracy <= 45f) -> gpsLoc
                gpsLoc != null && netLoc != null -> if (gpsLoc.time >= netLoc.time) gpsLoc else netLoc
                else -> gpsLoc ?: netLoc
            } ?: return
            handleIncomingLocation(chosen, forceCapture = false)
        } catch (_: Exception) {}
    }

    private fun handleIncomingLocation(location: Location, forceCapture: Boolean) {
        val accuracy = if (location.hasAccuracy()) location.accuracy.roundToInt() else null
        if (accuracy != null && accuracy > 110) {
            return
        }
        if (accuracy != null && accuracy > 65 && lastSentLocation != null) {
            return
        }

        val nowMs = System.currentTimeMillis()
        val prev = lastSentLocation
        val movedMeters = prev?.distanceTo(location) ?: 999f
        val elapsedSec = if (lastSentAtMs > 0L) maxOf(1f, (nowMs - lastSentAtMs) / 1000f) else 999f
        val derivedKmh = if (prev != null && lastSentAtMs > 0L) (movedMeters / elapsedSec) * 3.6f else 0f

        if (!forceCapture && prev != null && lastSentAtMs > 0L && ((movedMeters > 350f && elapsedSec < 12f) || derivedKmh > 130f)) {
            return
        }

        val prevAcc = if (prev != null && prev.hasAccuracy()) prev.accuracy else 20f
        val currAcc = accuracy?.toFloat() ?: 20f
        val uncertaintyMeters = minOf(100f, maxOf(18f, (prevAcc + currAcc) * 0.8f))
        val speedMps = if (location.hasSpeed() && location.speed >= 0f) location.speed.toDouble() else null
        val hwStationary = speedMps != null && speedMps < 0.3
        val isMoving = !hwStationary && ((speedMps != null && speedMps >= 1.1) || movedMeters >= uncertaintyMeters)
        val requiredGapMs = if (isMoving) 10_000L else 42_000L

        if (!forceCapture && lastSentAtMs > 0L && (nowMs - lastSentAtMs) < requiredGapMs) {
            return
        }

        val capturedIso = isoNow()
        lastSentAtMs = nowMs
        lastSentLocation = location

        val lat = String.format(Locale.US, "%.6f", location.latitude).toDouble()
        val lng = String.format(Locale.US, "%.6f", location.longitude).toDouble()
        val cleanSpeed = if (speedMps != null) String.format(Locale.US, "%.2f", speedMps).toDouble() else null

        TrackingDiagnosticsStore.recordGpsCapture(
            context = this,
            lat = lat,
            lng = lng,
            accuracy = accuracy,
            speedMps = cleanSpeed,
            provider = location.provider,
            capturedAtIso = capturedIso
        )

        val payload = JSONObject().apply {
            put("action", "ping")
            put("businessId", businessId)
            put("lat", lat)
            put("lng", lng)
            put("capturedAt", capturedIso)
            if (accuracy != null) put("accuracy", accuracy)
            if (cleanSpeed != null) put("speedMps", cleanSpeed)
            if (location.hasBearing()) put("heading", location.bearing.roundToInt())
            put("forceRoutePoint", false)
            put("source", "android_foreground_service")
        }

        runOnNetworkExecutor {
            flushQueueAndSend(payload, accuracy)
        }
    }

    private fun flushQueueOnly() {
        flushBatch(offlineQueue.peekAll(), null)
    }

    private fun flushQueueAndSend(latestPayload: JSONObject, accuracy: Int?) {
        val pending = offlineQueue.peekAll().toMutableList()
        pending.add(latestPayload)
        flushBatch(pending, accuracy)
    }

    @Synchronized
    private fun flushBatch(items: List<JSONObject>, latestAccuracy: Int?) {
        if (items.isEmpty()) {
            notifyStatusUpdated()
            return
        }
        acquireTimedUploadWakeLock()
        try {
            if (!OemOptimizationHelper.isNetworkConnected(this)) {
                offlineQueue.replaceAll(items)
                TrackingDiagnosticsStore.recordUploadResult(
                    context = this,
                    uploadedAtIso = null,
                    httpCode = 0,
                    status = "Offline (Queued)",
                    errorMessage = "${items.size} ping(s) saved offline waiting for internet."
                )
                updatePersistentNotification()
                notifyStatusUpdated()
                return
            }

            val remaining = mutableListOf<JSONObject>()
            var authRevoked = false
            var uploadedInBatch = 0
            var lastCode = 0
            var lastError: String? = null
            var hitNetworkFailure = false

            for (item in items) {
                if (authRevoked) break
                if (hitNetworkFailure) {
                    remaining.add(item)
                    continue
                }
                val result = postTrackingPayload(item)
                lastCode = result.first
                when {
                    lastCode in 200..299 -> {
                        val now = isoNow()
                        lastPingIso = now
                        lastPingAccuracy = latestAccuracy ?: if (item.has("accuracy")) item.optInt("accuracy") else lastPingAccuracy
                        uploadedInBatch += 1
                    }
                    lastCode == 401 || lastCode == 403 -> {
                        authRevoked = true
                        lastError = result.second ?: "Session expired or unauthorized"
                    }
                    else -> {
                        remaining.add(item)
                        lastError = result.second ?: (if (lastCode == 0) "Network timeout / unreachable" else "HTTP $lastCode")
                        if (lastCode == 0 || lastCode >= 500) {
                            hitNetworkFailure = true
                        }
                    }
                }
            }

            if (authRevoked) {
                offlineQueue.clear()
                clearStoredSession()
                TrackingDiagnosticsStore.resetSessionCounters(this)
                TrackingDiagnosticsStore.recordUploadResult(
                    context = this,
                    uploadedAtIso = null,
                    httpCode = lastCode,
                    status = "Auth Expired",
                    errorMessage = lastError
                )
                GpsWatchdogWorker.cancel(this)
                stopTrackingAndSelf()
                return
            }

            offlineQueue.replaceAll(remaining)
            if (uploadedInBatch > 0 && remaining.isEmpty()) {
                TrackingDiagnosticsStore.recordUploadResult(
                    context = this,
                    uploadedAtIso = isoNow(),
                    httpCode = lastCode,
                    status = "OK",
                    errorMessage = null,
                    incrementUploaded = uploadedInBatch
                )
            } else if (uploadedInBatch > 0) {
                TrackingDiagnosticsStore.recordUploadResult(
                    context = this,
                    uploadedAtIso = isoNow(),
                    httpCode = lastCode,
                    status = "Partial (${remaining.size} queued)",
                    errorMessage = lastError,
                    incrementUploaded = uploadedInBatch
                )
            } else {
                TrackingDiagnosticsStore.recordUploadResult(
                    context = this,
                    uploadedAtIso = null,
                    httpCode = lastCode,
                    status = if (lastCode == 0) "Offline (Queued)" else "Failed (HTTP $lastCode)",
                    errorMessage = lastError
                )
            }

            updatePersistentNotification()
            notifyStatusUpdated()
        } finally {
            releaseWakeLockSafely()
        }
    }

    private fun postTrackingPayload(payload: JSONObject): Pair<Int, String?> {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = URL("$apiBaseUrl/api/canvas/tracking")
            conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-canvas-visitor-token", sessionToken)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }
            val code = conn.responseCode
            val errMsg = if (code !in 200..299) {
                try {
                    conn.errorStream?.bufferedReader()?.readText()?.take(180)
                } catch (_: Exception) {
                    null
                }
            } else null
            Pair(code, errMsg)
        } catch (e: Exception) {
            Pair(0, e.message ?: "Network error")
        } finally {
            conn?.disconnect()
        }
    }

    private fun clearStoredSession() {
        getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE).edit().clear().apply()
        sessionToken = ""
    }

    private fun stopTrackingAndSelf() {
        isRunning = false
        mainHandler.removeCallbacks(heartbeatRunnable)
        try {
            fusedClient.removeLocationUpdates(locationCallback)
        } catch (_: Exception) {}
        releaseWakeLockSafely()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        notifyStatusUpdated()
        stopSelf()
    }

    private fun notifyStatusUpdated() {
        try {
            sendBroadcast(Intent(ACTION_STATUS_UPDATED).setPackage(packageName))
        } catch (_: Exception) {}
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Canvas Field Live GPS",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active during logged-in Field Visitor duty sessions only."
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotificationSubtitle(): String {
        val queued = if (::offlineQueue.isInitialized) offlineQueue.size() else 0
        return if (queued > 0) {
            "Active for $visitorName • $queued ping(s) queued offline"
        } else {
            "Active duty tracking for $visitorName"
        }
    }

    private fun updatePersistentNotification() {
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(buildNotificationSubtitle()))
        } catch (_: Exception) {}
    }

    private fun buildNotification(subtitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 0, openIntent, pendingFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Field GPS Active • $businessName")
            .setContentText("$subtitle • Stops on Duty End / Logout")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun isoNow(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    override fun onDestroy() {
        isRunning = false
        mainHandler.removeCallbacks(heartbeatRunnable)
        if (networkCallbackRegistered) {
            try {
                connectivityManager?.unregisterNetworkCallback(networkCallback)
            } catch (_: Exception) {}
            networkCallbackRegistered = false
        }
        try {
            fusedClient.removeLocationUpdates(locationCallback)
        } catch (_: Exception) {}
        releaseWakeLockSafely()
        try {
            networkExecutor.shutdown()
        } catch (_: Exception) {}
        if (TrackingDiagnosticsStore.isTrackingDesired(this) && sessionToken.isNotBlank()) {
            scheduleRecoveryAlarm()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "ACTION_START_DUTY_GPS"
        const val ACTION_STOP = "ACTION_STOP_DUTY_GPS"
        const val ACTION_FLUSH = "ACTION_FLUSH_OFFLINE_QUEUE"
        const val ACTION_RESTART = "ACTION_RESTART_DUTY_GPS"
        const val ACTION_STATUS_UPDATED = "com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq.ACTION_STATUS_UPDATED"
        const val PREFS_SESSION = "canvas_field_active_session"
        const val EXTRA_API_ORIGIN = "apiOrigin"
        const val EXTRA_BUSINESS_ID = "businessId"
        const val EXTRA_BUSINESS_NAME = "businessName"
        const val EXTRA_VISITOR_NAME = "visitorName"
        const val EXTRA_SESSION_TOKEN = "sessionToken"

        private const val CHANNEL_ID = "canvas_field_gps_channel"
        private const val NOTIFICATION_ID = 4401

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var lastPingIso: String? = null

        @Volatile
        var lastPingAccuracy: Int? = null
    }
}
