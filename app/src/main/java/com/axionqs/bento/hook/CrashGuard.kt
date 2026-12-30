package com.axionqs.bento.hook

import android.content.Context
import de.robv.android.xposed.XposedBridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Automatic SystemUI crash-loop circuit breaker.
 * Records hook startup timestamps in SystemUI's device-protected storage.
 * If SystemUI restarts >= 3 times within 30 seconds, the module enters Safe Mode
 * and leaves stock PixelOS Compose QS untouched until the user resets it.
 */
object CrashGuard {
    private const val GUARD_FILE = "axion_qs_bento_guard.json"
    private const val WINDOW_MS = 30_000L
    private const val MAX_STARTS_IN_WINDOW = 3

    @Volatile
    var safeModeActive: Boolean = false
        private set

    @Volatile
    var lastReason: String = ""
        private set

    @Volatile
    private var processStartChecked: Boolean = false

    @Volatile
    private var lastProcessResult: Boolean = true

    private fun guardFile(context: Context): File {
        val dp = context.createDeviceProtectedStorageContext()
        return File(dp.filesDir, GUARD_FILE)
    }

    private fun writeAtomic(file: File, content: String) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(file)) {
            file.writeText(content)
            tmp.delete()
        }
    }

    fun checkAndRecordStart(context: Context, enabled: Boolean): Boolean {
        if (!enabled) {
            safeModeActive = false
            lastReason = ""
            processStartChecked = true
            lastProcessResult = true
            runCatching { guardFile(context).delete() }
            return true
        }
        // Only record once per SystemUI process lifetime: rotating/theme changes recreate
        // QSFragmentCompose without SystemUI crashing or restarting.
        if (processStartChecked) {
            return lastProcessResult && !safeModeActive
        }
        processStartChecked = true
        return runCatching {
            val file = guardFile(context)
            val now = System.currentTimeMillis()
            val prev = if (file.exists()) {
                runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
            } else JSONObject()

            if (prev.optBoolean("tripped", false)) {
                safeModeActive = true
                lastReason = prev.optString("reason", "Safe mode previously tripped")
                lastProcessResult = false
                XposedBridge.log("[AxionQsBento] CrashGuard SAFE MODE active: $lastReason")
                return false
            }

            val arr = prev.optJSONArray("starts") ?: JSONArray()
            val recent = JSONArray()
            for (i in 0 until arr.length()) {
                val ts = arr.optLong(i, 0L)
                if (now - ts in 0..WINDOW_MS) {
                    recent.put(ts)
                }
            }
            recent.put(now)

            val out = JSONObject()
            out.put("starts", recent)
            if (recent.length() >= MAX_STARTS_IN_WINDOW) {
                val reason = "SystemUI restarted ${recent.length()}x within ${WINDOW_MS / 1000}s"
                out.put("tripped", true)
                out.put("reason", reason)
                writeAtomic(file, out.toString())
                safeModeActive = true
                lastReason = reason
                lastProcessResult = false
                XposedBridge.log("[AxionQsBento] CrashGuard TRIPPED: $reason")
                return false
            }

            out.put("tripped", false)
            writeAtomic(file, out.toString())
            safeModeActive = false
            lastProcessResult = true
            true
        }.getOrElse {
            XposedBridge.log("[AxionQsBento] CrashGuard error (failing open safely): ${it.message}")
            lastProcessResult = true
            true
        }
    }

    /** Clears start counter once SystemUI has stayed healthy for a few seconds. */
    fun markHealthy(context: Context) {
        runCatching {
            val file = guardFile(context)
            if (file.exists()) {
                val obj = JSONObject().apply {
                    put("tripped", false)
                    put("starts", JSONArray())
                    put("lastHealthyAt", System.currentTimeMillis())
                }
                writeAtomic(file, obj.toString())
            }
        }
    }

    fun tripNow(context: Context, reason: String) {
        runCatching {
            safeModeActive = true
            lastProcessResult = false
            lastReason = reason
            val obj = JSONObject().apply {
                put("tripped", true)
                put("reason", reason)
                put("starts", JSONArray())
            }
            writeAtomic(guardFile(context), obj.toString())
        }
        XposedBridge.log("[AxionQsBento] CrashGuard manual trip: $reason")
    }

    fun reset(context: Context) {
        runCatching {
            safeModeActive = false
            lastProcessResult = true
            processStartChecked = true
            lastReason = ""
            guardFile(context).delete()
        }
        XposedBridge.log("[AxionQsBento] CrashGuard reset")
    }
}
