package com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class ServiceRecoveryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (
            action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON" ||
            action == ACTION_RECOVER_GPS
        ) {
            tryStartService(context, if (action == ACTION_RECOVER_GPS) "task_removed" else "boot_or_update")
        }
    }

    companion object {
        const val ACTION_RECOVER_GPS = "com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq.ACTION_RECOVER_GPS"
        private const val RECOVERY_CHANNEL_ID = "canvas_field_gps_recovery_channel"
        private const val RECOVERY_NOTIFICATION_ID = 4402

        fun tryStartService(context: Context, reason: String): Boolean {
            if (!TrackingDiagnosticsStore.isTrackingDesired(context)) return false
            val prefs = context.getSharedPreferences(FieldLocationService.PREFS_SESSION, Context.MODE_PRIVATE)
            val token = prefs.getString(FieldLocationService.EXTRA_SESSION_TOKEN, "") ?: ""
            val businessId = prefs.getString(FieldLocationService.EXTRA_BUSINESS_ID, "") ?: ""
            if (token.isBlank() || businessId.isBlank()) return false

            val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!hasFine && !hasCoarse) return false

            val svcIntent = Intent(context, FieldLocationService::class.java).apply {
                action = FieldLocationService.ACTION_RESTART
                putExtra("recoveryReason", reason)
            }
            return try {
                ContextCompat.startForegroundService(context, svcIntent)
                true
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                    TrackingDiagnosticsStore.recordUploadResult(
                        context = context,
                        uploadedAtIso = null,
                        httpCode = 0,
                        status = "Paused by Android",
                        errorMessage = "System restricted background restart ($reason). Tap notification or open app to resume."
                    )
                    postResumeNotification(context)
                }
                false
            }
        }

        private fun postResumeNotification(context: Context) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val ch = NotificationChannel(
                        RECOVERY_CHANNEL_ID,
                        "GPS Recovery Alerts",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Alerts if battery saver paused background GPS."
                    }
                    nm.createNotificationChannel(ch)
                }
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pending = PendingIntent.getActivity(
                    context,
                    11,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val n = NotificationCompat.Builder(context, RECOVERY_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("Resume Field GPS Tracking")
                    .setContentText("Your phone closed background GPS. Tap to resume duty tracking.")
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(pending)
                    .build()
                nm.notify(RECOVERY_NOTIFICATION_ID, n)
            } catch (_: Exception) {}
        }
    }
}
