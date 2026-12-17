package com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class GpsWatchdogWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        if (TrackingDiagnosticsStore.isTrackingDesired(applicationContext) && !FieldLocationService.isRunning) {
            ServiceRecoveryReceiver.tryStartService(applicationContext, "watchdog")
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "canvas_field_gps_watchdog"

        fun schedule(context: Context) {
            try {
                val req = PeriodicWorkRequestBuilder<GpsWatchdogWorker>(15, TimeUnit.MINUTES).build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    req
                )
            } catch (_: Exception) {}
        }

        fun cancel(context: Context) {
            try {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            } catch (_: Exception) {}
        }
    }
}
