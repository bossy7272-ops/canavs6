package com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq

import android.content.Context
import org.json.JSONObject

object TrackingDiagnosticsStore {
    private const val PREFS_DIAG = "canvas_field_diagnostics"

    private const val KEY_TRACKING_DESIRED = "trackingDesired"
    private const val KEY_SERVICE_STARTED_AT = "serviceStartedAt"
    private const val KEY_RESTART_COUNT = "restartCount"
    private const val KEY_LAST_GPS_LAT = "lastGpsLat"
    private const val KEY_LAST_GPS_LNG = "lastGpsLng"
    private const val KEY_HAS_LAST_GPS = "hasLastGps"
    private const val KEY_LAST_GPS_ACC = "lastGpsAccuracy"
    private const val KEY_LAST_GPS_SPEED = "lastGpsSpeedMps"
    private const val KEY_LAST_GPS_PROVIDER = "lastGpsProvider"
    private const val KEY_LAST_GPS_AT = "lastGpsAt"
    private const val KEY_LAST_UPLOAD_AT = "lastUploadAt"
    private const val KEY_LAST_UPLOAD_CODE = "lastUploadHttpCode"
    private const val KEY_LAST_UPLOAD_STATUS = "lastUploadStatus"
    private const val KEY_LAST_UPLOAD_ERROR = "lastUploadError"
    private const val KEY_TOTAL_UPLOADED = "totalUploadedCount"

    fun setTrackingDesired(context: Context, desired: Boolean) {
        context.getSharedPreferences(PREFS_DIAG, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TRACKING_DESIRED, desired)
            .apply()
    }

    fun isTrackingDesired(context: Context): Boolean =
        context.getSharedPreferences(PREFS_DIAG, Context.MODE_PRIVATE)
            .getBoolean(KEY_TRACKING_DESIRED, false)

    fun recordServiceStarted(context: Context, startedAtIso: String, isRestart: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_DIAG, Context.MODE_PRIVATE)
        val restarts = prefs.getInt(KEY_RESTART_COUNT, 0) + if (isRestart) 1 else 0
        prefs.edit()
            .putBoolean(KEY_TRACKING_DESIRED, true)
            .putString(KEY_SERVICE_STARTED_AT, startedAtIso)
            .putInt(KEY_RESTART_COUNT, restarts)
            .apply()
    }

    fun resetSessionCounters(context: Context) {
        context.getSharedPreferences(PREFS_DIAG, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_TRACKING_DESIRED, false)
            .putInt(KEY_RESTART_COUNT, 0)
            .apply()
    }

    fun recordGpsCapture(
        context: Context,
        lat: Double,
        lng: Double,
        accuracy: Int?,
        speedMps: Double?,
        provider: String?,
        capturedAtIso: String
    ) {
        val editor = context.getSharedPreferences(PREFS_DIAG, Context.MODE_PRIVATE).edit()
        editor.putBoolean(KEY_HAS_LAST_GPS, true)
        editor.putString(KEY_LAST_GPS_LAT, lat.toString())
        editor.putString(KEY_LAST_GPS_LNG, lng.toString())
        if (accuracy != null) editor.putInt(KEY_LAST_GPS_ACC, accuracy) else editor.remove(KEY_LAST_GPS_ACC)
        if (speedMps != null) editor.putString(KEY_LAST_GPS_SPEED, speedMps.toString()) else editor.remove(KEY_LAST_GPS_SPEED)
        editor.putString(KEY_LAST_GPS_PROVIDER, provider ?: "fused")
        editor.putString(KEY_LAST_GPS_AT, capturedAtIso)
        editor.apply()
    }

    fun recordUploadResult(
        context: Context,
        uploadedAtIso: String?,
        httpCode: Int,
        status: String,
        errorMessage: String?,
        incrementUploaded: Int = 0
    ) {
        val prefs = context.getSharedPreferences(PREFS_DIAG, Context.MODE_PRIVATE)
        val prevCount = prefs.getInt(KEY_TOTAL_UPLOADED, 0)
        val editor = prefs.edit()
        if (!uploadedAtIso.isNullOrBlank()) {
            editor.putString(KEY_LAST_UPLOAD_AT, uploadedAtIso)
        }
        editor.putInt(KEY_LAST_UPLOAD_CODE, httpCode)
        editor.putString(KEY_LAST_UPLOAD_STATUS, status)
        if (!errorMessage.isNullOrBlank()) {
            editor.putString(KEY_LAST_UPLOAD_ERROR, errorMessage.take(180))
        } else {
            editor.remove(KEY_LAST_UPLOAD_ERROR)
        }
        if (incrementUploaded > 0) {
            editor.putInt(KEY_TOTAL_UPLOADED, prevCount + incrementUploaded)
        }
        editor.apply()
    }

    fun readSnapshot(context: Context): JSONObject {
        val prefs = context.getSharedPreferences(PREFS_DIAG, Context.MODE_PRIVATE)
        val hasGps = prefs.getBoolean(KEY_HAS_LAST_GPS, false)
        return JSONObject().apply {
            put("trackingDesired", prefs.getBoolean(KEY_TRACKING_DESIRED, false))
            put("serviceStartedAt", prefs.getString(KEY_SERVICE_STARTED_AT, null) ?: JSONObject.NULL)
            put("serviceRestartCount", prefs.getInt(KEY_RESTART_COUNT, 0))
            put("hasLastGps", hasGps)
            put("lastGpsLat", if (hasGps) prefs.getString(KEY_LAST_GPS_LAT, null)?.toDoubleOrNull() ?: JSONObject.NULL else JSONObject.NULL)
            put("lastGpsLng", if (hasGps) prefs.getString(KEY_LAST_GPS_LNG, null)?.toDoubleOrNull() ?: JSONObject.NULL else JSONObject.NULL)
            put("lastGpsAccuracy", if (prefs.contains(KEY_LAST_GPS_ACC)) prefs.getInt(KEY_LAST_GPS_ACC, 0) else JSONObject.NULL)
            put("lastGpsSpeedMps", prefs.getString(KEY_LAST_GPS_SPEED, null)?.toDoubleOrNull() ?: JSONObject.NULL)
            put("lastGpsProvider", prefs.getString(KEY_LAST_GPS_PROVIDER, null) ?: JSONObject.NULL)
            put("lastGpsAt", prefs.getString(KEY_LAST_GPS_AT, null) ?: JSONObject.NULL)
            put("lastUploadAt", prefs.getString(KEY_LAST_UPLOAD_AT, null) ?: JSONObject.NULL)
            put("lastUploadHttpCode", prefs.getInt(KEY_LAST_UPLOAD_CODE, 0))
            put("lastUploadStatus", prefs.getString(KEY_LAST_UPLOAD_STATUS, null) ?: JSONObject.NULL)
            put("lastUploadError", prefs.getString(KEY_LAST_UPLOAD_ERROR, null) ?: JSONObject.NULL)
            put("totalUploadedCount", prefs.getInt(KEY_TOTAL_UPLOADED, 0))
        }
    }
}
