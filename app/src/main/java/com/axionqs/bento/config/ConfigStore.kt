package com.axionqs.bento.config

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import de.robv.android.xposed.XSharedPreferences

/**
 * Dual-path configuration store:
 * - Companion app writes to world-readable SharedPreferences (when LSPosed is active)
 *   and falls back to MODE_PRIVATE seamlessly before activation.
 * - SystemUI reads live via ContentProvider first, then falls back to XSharedPreferences.
 */
object ConfigStore {
    const val MODULE_PACKAGE = "com.axionqs.bento"

    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    fun getAppPrefs(context: Context): SharedPreferences {
        return try {
            context.getSharedPreferences(QsConfig.PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            context.getSharedPreferences(QsConfig.PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun saveConfig(
        context: Context,
        config: QsConfig,
        notifySystemUi: Boolean = true,
        syncCommit: Boolean = false
    ) {
        val json = config.toJson()
        val prefs = getAppPrefs(context)
        val editor = prefs.edit().putString(QsConfig.KEY_CONFIG_JSON, json)
        if (syncCommit) editor.commit() else editor.apply()

        // Also mirror to device-protected storage so Direct Boot / early SystemUI can read it.
        runCatching {
            val dpCtx = context.createDeviceProtectedStorageContext()
            val dpEditor = dpCtx.getSharedPreferences(QsConfig.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(QsConfig.KEY_CONFIG_JSON, json)
            if (syncCommit) dpEditor.commit() else dpEditor.apply()
        }

        if (notifySystemUi) {
            runCatching {
                context.contentResolver.notifyChange(
                    Uri.parse("content://${QsConfig.PROVIDER_AUTHORITY}/config"),
                    null
                )
            }
            runCatching {
                context.sendBroadcast(Intent(QsConfig.ACTION_CONFIG_UPDATED).apply {
                    setPackage("com.android.systemui")
                    putExtra(QsConfig.KEY_CONFIG_JSON, json)
                })
            }
        }
    }

    fun loadConfig(context: Context): QsConfig {
        val raw = runCatching {
            getAppPrefs(context).getString(QsConfig.KEY_CONFIG_JSON, null)
        }.getOrNull()
        return QsConfig.fromJson(raw)
    }

    fun loadInSystemUi(context: Context): QsConfig {
        // 1) Try ContentProvider (always freshest, works without reboot)
        val fromProvider = runCatching {
            val uri = Uri.parse("content://${QsConfig.PROVIDER_AUTHORITY}")
            val res: Bundle? = context.contentResolver.call(uri, "getConfig", null, null)
            res?.getString(QsConfig.KEY_CONFIG_JSON)
        }.getOrNull()
        if (!fromProvider.isNullOrBlank()) {
            return QsConfig.fromJson(fromProvider)
        }

        // 2) Fallback to LSPosed XSharedPreferences (Direct Boot / pre-provider-ready)
        val fromXsp = runCatching {
            val xsp = XSharedPreferences(MODULE_PACKAGE, QsConfig.PREFS_NAME)
            xsp.makeWorldReadable()
            xsp.reload()
            xsp.getString(QsConfig.KEY_CONFIG_JSON, null)
        }.getOrNull()
        return QsConfig.fromJson(fromXsp)
    }

    fun saveFromSystemUi(context: Context, config: QsConfig): Boolean = runCatching {
        val uri = Uri.parse("content://${QsConfig.PROVIDER_AUTHORITY}")
        val extras = Bundle().apply {
            putString(QsConfig.KEY_CONFIG_JSON, config.toJson())
        }
        val res = context.contentResolver.call(uri, "saveConfig", null, extras)
        res?.getBoolean("ok", false) == true
    }.getOrDefault(false)

    fun reportStatusToApp(context: Context, status: String, diagnostics: String) {
        runCatching {
            val uri = Uri.parse("content://${QsConfig.PROVIDER_AUTHORITY}")
            val extras = Bundle().apply {
                putString("status", status)
                putString("diagnostics", diagnostics)
                putLong("updatedAt", System.currentTimeMillis())
            }
            context.contentResolver.call(uri, "reportStatus", null, extras)
        }
    }

    fun getLastStatus(context: Context): Triple<String, String, Long> {
        val prefs = context.getSharedPreferences("axion_qs_diagnostics", Context.MODE_PRIVATE)
        val status = prefs.getString("status", "Waiting for SystemUI hook...") ?: "Unknown"
        val diag = prefs.getString("diagnostics", "Enable module in LSPosed (scope: SystemUI) and restart SystemUI.") ?: ""
        val ts = prefs.getLong("updatedAt", 0L)
        return Triple(status, diag, ts)
    }
}
