package com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class OfflinePingQueue(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun enqueue(payload: JSONObject) {
        val list = readAll()
        list.put(payload)
        val trimmed = JSONArray()
        val start = maxOf(0, list.length() - MAX_ITEMS)
        for (i in start until list.length()) {
            trimmed.put(list.getJSONObject(i))
        }
        prefs.edit().putString(KEY_QUEUE, trimmed.toString()).commit()
    }

    @Synchronized
    fun peekAll(): List<JSONObject> {
        val arr = readAll()
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    @Synchronized
    fun replaceAll(remaining: List<JSONObject>) {
        val arr = JSONArray()
        remaining.takeLast(MAX_ITEMS).forEach { arr.put(it) }
        prefs.edit().putString(KEY_QUEUE, arr.toString()).commit()
    }

    @Synchronized
    fun oldestCapturedAt(): String? {
        val arr = readAll()
        if (arr.length() == 0) return null
        val first = arr.optJSONObject(0) ?: return null
        val ts = first.optString("capturedAt", "")
        return ts.ifBlank { null }
    }

    @Synchronized
    fun size(): Int = readAll().length()

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_QUEUE).commit()
    }

    private fun readAll(): JSONArray {
        val raw = prefs.getString(KEY_QUEUE, null) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    companion object {
        private const val PREFS_NAME = "canvas_field_ping_queue"
        private const val KEY_QUEUE = "pending_pings"
        private const val MAX_ITEMS = 500
    }
}
