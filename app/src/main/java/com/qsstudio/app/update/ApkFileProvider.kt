package com.qsstudio.app.update

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Pure Android Framework ContentProvider (zero AndroidX FileProvider deps).
 * Serves strictly:
 * 1) Verified downloaded update APK from cacheDir/updates/app-release.apk
 * 2) Uncut diagnostic report from cacheDir/reports/qs_studio_full_logs.txt
 */
class ApkFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.qsstudio.app.updateprovider"
        private const val APK_PATH_SEGMENT = "update/app-release.apk"
        private const val REPORT_PATH_SEGMENT = "report/qs_studio_full_logs.txt"
        private const val MIME_APK = "application/vnd.android.package-archive"
        private const val MIME_TXT = "text/plain"

        fun apkFile(context: Context): File {
            val dir = File(context.cacheDir, "updates")
            if (!dir.exists()) dir.mkdirs()
            return File(dir, "app-release.apk")
        }

        fun reportFile(context: Context): File {
            val dir = File(context.cacheDir, "reports")
            if (!dir.exists()) dir.mkdirs()
            return File(dir, "qs_studio_full_logs.txt")
        }

        fun uriForUpdateApk(): Uri = Uri.parse("content://$AUTHORITY/$APK_PATH_SEGMENT")

        fun uriForReportTxt(): Uri = Uri.parse("content://$AUTHORITY/$REPORT_PATH_SEGMENT")
    }

    override fun onCreate(): Boolean = true

    private fun resolveVerifiedFile(uri: Uri): Pair<File, String> {
        val ctx = context ?: throw FileNotFoundException("No context")
        if (uri.authority != AUTHORITY) {
            throw FileNotFoundException("Unsupported authority: $uri")
        }
        val (rootDir, target, mime) = when (uri.path) {
            "/$APK_PATH_SEGMENT" -> Triple(File(ctx.cacheDir, "updates"), apkFile(ctx), MIME_APK)
            "/$REPORT_PATH_SEGMENT" -> Triple(File(ctx.cacheDir, "reports"), reportFile(ctx), MIME_TXT)
            else -> throw FileNotFoundException("Unsupported URI: $uri")
        }
        val rootCanonical = rootDir.canonicalPath
        val targetCanonical = target.canonicalPath
        if (!targetCanonical.startsWith("$rootCanonical${File.separator}") || !target.isFile) {
            throw FileNotFoundException("File not found: ${target.name}")
        }
        return target to mime
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only provider")
        val (file, _) = resolveVerifiedFile(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = when (uri.path) {
        "/$REPORT_PATH_SEGMENT" -> MIME_TXT
        else -> MIME_APK
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val (file, _) = resolveVerifiedFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        return MatrixCursor(cols, 1).apply { addRow(row) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
