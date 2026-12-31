package com.qsstudio.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.qsstudio.app.BuildConfig
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Serverless GitHub Releases in-app updater (pure Android Framework, zero deps).
 *
 * - Queries GitHub Releases API (including prereleases such as -alpha tags).
 * - Public repos work with zero setup and zero tokens.
 * - Private repos can optionally store a read-only fine-grained PAT locally on-device
 *   (sent only to api.github.com; never forwarded across S3/CDN redirects).
 * - Downloads app-release.apk to cacheDir/updates/, verifies SHA-256 digest when provided,
 *   and hands off to Android's native Package Installer via ApkFileProvider.
 */
object AppUpdater {

    const val REPO_OWNER = "sidrenx"
    const val REPO_NAME = "qs-studio-releases"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    private const val RELEASES_API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases?per_page=10"

    private const val PREFS_NAME = "axion_updater"
    private const val KEY_AUTO_CHECK = "auto_check"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_SKIPPED_TAG = "skipped_tag"
    private const val KEY_GITHUB_TOKEN = "github_token"
    private const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours

    private val mainHandler = Handler(Looper.getMainLooper())

    data class UpdateInfo(
        val tagName: String,
        val versionName: String,
        val title: String,
        val notes: String,
        val htmlUrl: String,
        val assetName: String,
        val browserDownloadUrl: String,
        val apiAssetUrl: String,
        val sizeBytes: Long,
        val sha256Hex: String?
    )

    sealed class CheckResult {
        data class UpdateAvailable(val info: UpdateInfo) : CheckResult()
        data class UpToDate(val currentVersion: String, val latestTag: String?) : CheckResult()
        data class AuthRequired(val httpCode: Int, val hasToken: Boolean) : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    sealed class DownloadResult {
        data class Ready(val file: File) : DownloadResult()
        data class Error(val message: String) : DownloadResult()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isAutoCheckEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CHECK, true)

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun isBetaChannelEnabled(context: Context): Boolean {
        val def = BuildConfig.VERSION_NAME.contains("beta", ignoreCase = true) ||
            BuildConfig.VERSION_NAME.contains("oxy", ignoreCase = true)
        return prefs(context).getBoolean("beta_channel", def)
    }

    fun setBetaChannelEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("beta_channel", enabled).remove(KEY_SKIPPED_TAG).apply()
    }

    fun getToken(context: Context): String =
        prefs(context).getString(KEY_GITHUB_TOKEN, "")?.trim().orEmpty()

    fun setToken(context: Context, token: String) {
        prefs(context).edit().putString(KEY_GITHUB_TOKEN, token.trim()).apply()
    }

    fun getSkippedTag(context: Context): String =
        prefs(context).getString(KEY_SKIPPED_TAG, "")?.trim().orEmpty()

    fun setSkippedTag(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_SKIPPED_TAG, tag.trim()).apply()
    }

    fun clearSkippedTag(context: Context) {
        prefs(context).edit().remove(KEY_SKIPPED_TAG).apply()
    }

    fun shouldAutoCheckNow(context: Context): Boolean {
        if (!isAutoCheckEnabled(context)) return false
        val last = prefs(context).getLong(KEY_LAST_CHECK_MS, 0L)
        return (System.currentTimeMillis() - last) >= AUTO_CHECK_INTERVAL_MS
    }

    fun cleanupStaleApk(context: Context) {
        runCatching {
            val f = ApkFileProvider.apkFile(context)
            if (f.exists()) f.delete()
        }
    }

    fun checkForUpdate(
        context: Context,
        isManual: Boolean,
        onResult: (CheckResult) -> Unit
    ) {
        val appCtx = context.applicationContext
        val token = getToken(appCtx)
        thread(name = "AxionUpdaterCheck", isDaemon = true) {
            val result = performCheck(appCtx, token, isManual)
            mainHandler.post { onResult(result) }
        }
    }

    /**
     * Always fetches the latest release's app-beta.apk (com.qsstudio.beta)
     * even when the main stable app is already on the same version number.
     */
    fun checkLatestBetaApk(
        context: Context,
        onResult: (CheckResult) -> Unit
    ) {
        val appCtx = context.applicationContext
        val token = getToken(appCtx)
        thread(name = "QsStudioBetaLookup", isDaemon = true) {
            val result = performBetaApkLookup(token)
            mainHandler.post { onResult(result) }
        }
    }

    private fun performBetaApkLookup(token: String): CheckResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                useCaches = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "QsStudio/${BuildConfig.VERSION_NAME}")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                if (token.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            val code = conn.responseCode
            if (code == 403 && token.isEmpty()) {
                val fb = performWebLatestBetaFallback()
                if (fb != null) return fb
            }
            if (code == 401 || code == 403 || code == 404) {
                return CheckResult.AuthRequired(code, token.isNotEmpty())
            }
            if (code !in 200..299) {
                return CheckResult.Error("GitHub returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(body)
            var best: UpdateInfo? = null
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("draft", false)) continue
                val tag = obj.optString("tag_name", "").trim()
                if (tag.isEmpty()) continue
                val assets = obj.optJSONArray("assets") ?: continue
                var betaAsset: org.json.JSONObject? = null
                for (j in 0 until assets.length()) {
                    val a = assets.optJSONObject(j) ?: continue
                    if (a.optString("name", "").equals("app-beta.apk", ignoreCase = true)) {
                        betaAsset = a
                        break
                    }
                }
                if (betaAsset == null) continue
                val digestRaw = betaAsset.optString("digest", "")
                val sha256 = if (digestRaw.startsWith("sha256:", ignoreCase = true)) {
                    digestRaw.substringAfter(':').trim().lowercase().takeIf { it.length == 64 }
                } else null
                val candidate = UpdateInfo(
                    tagName = tag,
                    versionName = normalizeVersion(tag),
                    title = "QS Studio Beta ($tag)",
                    notes = obj.optString("body", "").trim(),
                    htmlUrl = obj.optString("html_url", RELEASES_PAGE_URL).ifBlank { RELEASES_PAGE_URL },
                    assetName = "app-beta.apk",
                    browserDownloadUrl = betaAsset.optString("browser_download_url", ""),
                    apiAssetUrl = betaAsset.optString("url", ""),
                    sizeBytes = betaAsset.optLong("size", -1L),
                    sha256Hex = sha256
                )
                if (best == null || compareVersions(candidate.versionName, best.versionName) > 0) {
                    best = candidate
                }
            }
            if (best != null) CheckResult.UpdateAvailable(best)
            else CheckResult.Error("No app-beta.apk found in recent releases")
        } catch (t: Throwable) {
            CheckResult.Error(t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun performWebLatestBetaFallback(): CheckResult? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$RELEASES_PAGE_URL/latest").openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "HEAD"
                connectTimeout = 8_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("User-Agent", "QsStudio/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location").orEmpty()
            if (code !in 300..399 || !loc.contains("/releases/tag/")) return null
            val tag = loc.substringAfter("/releases/tag/").substringBefore('?').substringBefore('/').trim()
            if (tag.isEmpty()) return null
            CheckResult.UpdateAvailable(
                UpdateInfo(
                    tagName = tag,
                    versionName = normalizeVersion(tag),
                    title = "QS Studio Beta ($tag)",
                    notes = "Side-by-side beta APK (com.qsstudio.beta) found via GitHub Releases fallback.",
                    htmlUrl = "$RELEASES_PAGE_URL/tag/$tag",
                    assetName = "app-beta.apk",
                    browserDownloadUrl = "$RELEASES_PAGE_URL/download/$tag/app-beta.apk",
                    apiAssetUrl = "",
                    sizeBytes = -1L,
                    sha256Hex = null
                )
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun performCheck(context: Context, token: String, isManual: Boolean): CheckResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                useCaches = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "QsStudio/${BuildConfig.VERSION_NAME}")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                if (token.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $token")
                }
            }
            val code = conn.responseCode
            if (code == 403 && token.isEmpty()) {
                val fallback = performWebLatestFallback(context, isManual)
                if (fallback != null) return fallback
            }
            if (code == 401 || code == 403 || code == 404) {
                return CheckResult.AuthRequired(code, token.isNotEmpty())
            }
            if (code !in 200..299) {
                return CheckResult.Error("GitHub returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            prefs(context).edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()

            val arr = JSONArray(body)
            val betaEnabled = isBetaChannelEnabled(context)
            val wantedAsset = if (betaEnabled) "app-beta.apk" else "app-release.apk"
            var bestStable: UpdateInfo? = null
            var bestAny: UpdateInfo? = null
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("draft", false)) continue
                val isPrerelease = obj.optBoolean("prerelease", false)
                val tag = obj.optString("tag_name", "").trim()
                if (tag.isEmpty()) continue
                val assets = obj.optJSONArray("assets") ?: continue
                var apkAsset: org.json.JSONObject? = null
                for (j in 0 until assets.length()) {
                    val a = assets.optJSONObject(j) ?: continue
                    val name = a.optString("name", "")
                    if (name.equals(wantedAsset, ignoreCase = true)) {
                        apkAsset = a
                        break
                    }
                    if (apkAsset == null && name.equals("app-release.apk", ignoreCase = true)) {
                        apkAsset = a
                    } else if (apkAsset == null && name.endsWith(".apk", ignoreCase = true)) {
                        apkAsset = a
                    }
                }
                if (apkAsset == null) continue
                val digestRaw = apkAsset.optString("digest", "")
                val sha256 = if (digestRaw.startsWith("sha256:", ignoreCase = true)) {
                    digestRaw.substringAfter(':').trim().lowercase().takeIf { it.length == 64 }
                } else null
                val candidate = UpdateInfo(
                    tagName = tag,
                    versionName = normalizeVersion(tag),
                    title = obj.optString("name", tag).ifBlank { tag },
                    notes = obj.optString("body", "").trim(),
                    htmlUrl = obj.optString("html_url", RELEASES_PAGE_URL).ifBlank { RELEASES_PAGE_URL },
                    assetName = apkAsset.optString("name", "app-release.apk"),
                    browserDownloadUrl = apkAsset.optString("browser_download_url", ""),
                    apiAssetUrl = apkAsset.optString("url", ""),
                    sizeBytes = apkAsset.optLong("size", -1L),
                    sha256Hex = sha256
                )
                if (bestAny == null || compareVersions(candidate.versionName, bestAny.versionName) > 0) {
                    bestAny = candidate
                }
                if (!isPrerelease && (bestStable == null || compareVersions(candidate.versionName, bestStable.versionName) > 0)) {
                    bestStable = candidate
                }
            }

            val best = if (betaEnabled) bestAny else (bestStable ?: bestAny)
            if (best == null) {
                return CheckResult.UpToDate(BuildConfig.VERSION_NAME, null)
            }
            val current = normalizeVersion(BuildConfig.VERSION_NAME).let {
                if (BuildConfig.IS_BETA) it.removeSuffix("-beta") else it
            }
            val newer = compareVersions(best.versionName, current) > 0
            if (newer) {
                if (!isManual && getSkippedTag(context) == best.tagName) {
                    CheckResult.UpToDate(BuildConfig.VERSION_NAME, best.tagName)
                } else {
                    CheckResult.UpdateAvailable(best)
                }
            } else {
                CheckResult.UpToDate(BuildConfig.VERSION_NAME, best.tagName)
            }
        } catch (t: Throwable) {
            CheckResult.Error(t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * Fallback for public repos when api.github.com returns HTTP 403 (IP rate limit).
     * Follows the public /releases/latest redirect (no API quota required).
     */
    private fun performWebLatestFallback(context: Context, isManual: Boolean): CheckResult? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$RELEASES_PAGE_URL/latest").openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "HEAD"
                connectTimeout = 8_000
                readTimeout = 8_000
                useCaches = false
                setRequestProperty("User-Agent", "QsStudio/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location").orEmpty()
            if (code !in 300..399 || !loc.contains("/releases/tag/")) return null
            val tag = loc.substringAfter("/releases/tag/").substringBefore('?').substringBefore('/').trim()
            if (tag.isEmpty()) return null
            prefs(context).edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()
            val assetName = if (isBetaChannelEnabled(context)) "app-beta.apk" else "app-release.apk"
            val candidate = UpdateInfo(
                tagName = tag,
                versionName = normalizeVersion(tag),
                title = tag,
                notes = "Found via GitHub Releases fallback (API rate limit bypassed).",
                htmlUrl = "$RELEASES_PAGE_URL/tag/$tag",
                assetName = assetName,
                browserDownloadUrl = "$RELEASES_PAGE_URL/download/$tag/$assetName",
                apiAssetUrl = "",
                sizeBytes = -1L,
                sha256Hex = null
            )
            val current = normalizeVersion(BuildConfig.VERSION_NAME).let {
                if (BuildConfig.IS_BETA) it.removeSuffix("-beta") else it
            }
            val newer = compareVersions(candidate.versionName, current) > 0
            if (newer) {
                if (!isManual && getSkippedTag(context) == candidate.tagName) {
                    CheckResult.UpToDate(BuildConfig.VERSION_NAME, candidate.tagName)
                } else {
                    CheckResult.UpdateAvailable(candidate)
                }
            } else {
                CheckResult.UpToDate(BuildConfig.VERSION_NAME, candidate.tagName)
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun downloadUpdate(
        context: Context,
        info: UpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (DownloadResult) -> Unit
    ) {
        val appCtx = context.applicationContext
        val token = getToken(appCtx)
        thread(name = "AxionUpdaterDownload", isDaemon = true) {
            val res = performDownload(appCtx, info, token, onProgress)
            mainHandler.post { onComplete(res) }
        }
    }

    private fun performDownload(
        context: Context,
        info: UpdateInfo,
        token: String,
        onProgress: (Long, Long) -> Unit
    ): DownloadResult {
        val dest = ApkFileProvider.apkFile(context)
        val tmp = File(dest.parentFile, "app-release.apk.part")
        return try {
            if (tmp.exists()) tmp.delete()
            // Private repos require hitting apiAssetUrl with Accept: application/octet-stream + Bearer token;
            // public repos can use browserDownloadUrl directly. Never forward Authorization across redirects.
            var currentUrl = if (token.isNotEmpty() && info.apiAssetUrl.isNotBlank()) {
                info.apiAssetUrl
            } else {
                info.browserDownloadUrl.ifBlank { info.apiAssetUrl }
            }
            if (currentUrl.isBlank()) return DownloadResult.Error("Missing APK download URL")

            var conn: HttpURLConnection? = null
            var hops = 0
            var sendAuth = token.isNotEmpty()
            while (hops < 6) {
                val urlObj = URL(currentUrl)
                val isGitHubApi = urlObj.host.equals("api.github.com", ignoreCase = true)
                conn = (urlObj.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    useCaches = false
                    setRequestProperty("User-Agent", "QsStudio/${BuildConfig.VERSION_NAME}")
                    if (isGitHubApi) {
                        setRequestProperty("Accept", "application/octet-stream")
                        if (sendAuth && token.isNotEmpty()) {
                            setRequestProperty("Authorization", "Bearer $token")
                        }
                    }
                }
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    conn = null
                    if (loc.isNullOrBlank()) return DownloadResult.Error("Broken download redirect ($code)")
                    currentUrl = URL(urlObj, loc).toString()
                    sendAuth = false // Never leak token to S3 / CDN redirect target
                    hops++
                    continue
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    conn = null
                    return DownloadResult.Error("Download failed (HTTP $code)")
                }
                break
            }

            val finalConn = conn ?: return DownloadResult.Error("Too many redirects")
            val total = finalConn.contentLengthLong.takeIf { it > 0L } ?: info.sizeBytes
            val md = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastUiMs = 0L

            try {
                finalConn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            md.update(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastUiMs > 80L) {
                                lastUiMs = now
                                val dCopy = downloaded
                                mainHandler.post { onProgress(dCopy, total) }
                            }
                        }
                        output.flush()
                    }
                }
            } finally {
                runCatching { finalConn.disconnect() }
            }

            mainHandler.post { onProgress(downloaded, if (total > 0L) total else downloaded) }

            if (downloaded < 10_000L) {
                tmp.delete()
                return DownloadResult.Error("Downloaded file looks incomplete ($downloaded bytes)")
            }

            if (!info.sha256Hex.isNullOrBlank()) {
                val actualHex = md.digest().joinToString("") { "%02x".format(it) }
                if (!actualHex.equals(info.sha256Hex, ignoreCase = true)) {
                    tmp.delete()
                    return DownloadResult.Error("SHA-256 verification failed. Try downloading again.")
                }
            }

            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            DownloadResult.Ready(dest)
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            DownloadResult.Error(t.message ?: t.javaClass.simpleName)
        }
    }

    /** Returns true if installer intent was launched, false if user needs to allow "Install unknown apps". */
    fun launchInstaller(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.packageManager.canRequestPackageInstalls()) {
                runCatching {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(permIntent)
                }
                return false
            }
        }
        val uri = ApkFileProvider.uriForUpdateApk()
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(java.util.Locale.US, "%.2f MB", mb)
        else String.format(java.util.Locale.US, "%d KB", (bytes / 1024L).coerceAtLeast(1L))
    }

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    /**
     * SemVer-aware comparator supporting prerelease tags (e.g. 0.6.5-alpha > 0.6.4-alpha,
     * 0.6.4 > 0.6.4-alpha, 0.6.4-beta.2 > 0.6.4-alpha.9).
     */
    fun compareVersions(aRaw: String, bRaw: String): Int {
        val a = normalizeVersion(aRaw)
        val b = normalizeVersion(bRaw)
        if (a == b) return 0

        val aCore = a.substringBefore('-')
        val bCore = b.substringBefore('-')
        val aNums = aCore.split('.').map { it.toIntOrNull() ?: 0 }
        val bNums = bCore.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(aNums.size, bNums.size)
        for (i in 0 until maxLen) {
            val av = aNums.getOrElse(i) { 0 }
            val bv = bNums.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }

        val aPre = a.substringAfter('-', "")
        val bPre = b.substringAfter('-', "")
        if (aPre.isEmpty() && bPre.isEmpty()) return 0
        if (aPre.isEmpty()) return 1  // stable > prerelease
        if (bPre.isEmpty()) return -1

        val aParts = aPre.split('.')
        val bParts = bPre.split('.')
        val preMax = maxOf(aParts.size, bParts.size)
        for (i in 0 until preMax) {
            val ap = aParts.getOrNull(i) ?: return -1
            val bp = bParts.getOrNull(i) ?: return 1
            val an = ap.toIntOrNull()
            val bn = bp.toIntOrNull()
            val cmp = when {
                an != null && bn != null -> an.compareTo(bn)
                else -> ap.lowercase().compareTo(bp.lowercase())
            }
            if (cmp != 0) return cmp
        }
        return 0
    }
}
