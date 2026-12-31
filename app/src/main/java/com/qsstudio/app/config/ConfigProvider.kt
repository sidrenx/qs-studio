package com.qsstudio.app.config

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/**
 * Lightweight config bridge allowing SystemUI to fetch live QS layout parameters
 * and write back diagnostic status without requiring root file-polling.
 */
class ConfigProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        return when (method) {
            "getConfig" -> {
                val dpJson = runCatching {
                    ctx.createDeviceProtectedStorageContext()
                        .getSharedPreferences(QsConfig.PREFS_NAME, Context.MODE_PRIVATE)
                        .getString(QsConfig.KEY_CONFIG_JSON, null)
                }.getOrNull()
                val appJson = runCatching { ConfigStore.loadConfig(ctx).toJson() }.getOrNull()
                val json = appJson?.takeIf { it.isNotBlank() } ?: dpJson ?: "{}"
                Bundle().apply {
                    putString(QsConfig.KEY_CONFIG_JSON, json)
                }
            }

            "reportStatus" -> {
                if (!isAllowedWriter(ctx)) return null
                val status = extras?.getString("status") ?: return null
                val diagnostics = extras.getString("diagnostics") ?: ""
                val updatedAt = extras.getLong("updatedAt", System.currentTimeMillis())
                ctx.getSharedPreferences("axion_qs_diagnostics", Context.MODE_PRIVATE)
                    .edit()
                    .putString("status", status)
                    .putString("diagnostics", diagnostics)
                    .putLong("updatedAt", updatedAt)
                    .apply()
                Bundle().apply { putBoolean("ok", true) }
            }

            "saveConfig" -> {
                if (!isAllowedWriter(ctx)) return null
                val raw = extras?.getString(QsConfig.KEY_CONFIG_JSON) ?: return null
                val parsed = QsConfig.fromJsonOrNull(raw) ?: return null
                ConfigStore.saveConfig(ctx, parsed, notifySystemUi = false, syncCommit = true)
                Bundle().apply { putBoolean("ok", true) }
            }

            "appendLog" -> {
                if (!isAllowedWriter(ctx)) return null
                val chunk = extras?.getString("chunk") ?: return null
                MicroLogger.appendToLocalFile(ctx, chunk)
                Bundle().apply { putBoolean("ok", true) }
            }

            "getLogs" -> {
                if (Binder.getCallingUid() != Process.myUid()) return null
                val maxBytes = extras?.getInt("maxBytes", 260_000) ?: 260_000
                Bundle().apply {
                    putString("logs", MicroLogger.readRecent(ctx, maxBytes))
                    putLong("bytes", MicroLogger.fileSizeBytes(ctx))
                }
            }

            "clearLogs" -> {
                if (Binder.getCallingUid() != Process.myUid()) return null
                MicroLogger.clearLocal(ctx)
                Bundle().apply { putBoolean("ok", true) }
            }

            else -> null
        }
    }

    private fun isAllowedWriter(ctx: Context): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid() || callingUid == Process.SYSTEM_UID) return true
        val packages = ctx.packageManager.getPackagesForUid(callingUid) ?: return false
        return packages.any { it == "com.android.systemui" }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
