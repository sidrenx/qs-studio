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
 * Serves strictly the verified downloaded update APK from cacheDir/updates/app-release.apk.
 */
class ApkFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "${com.qsstudio.app.BuildConfig.APPLICATION_ID}.updateprovider"
        private const val APK_PATH_SEGMENT = "update/app-release.apk"
        private const val MIME_APK = "application/vnd.android.package-archive"

        fun apkFile(context: Context): File {
            val dir = File(context.cacheDir, "updates")
            if (!dir.exists()) dir.mkdirs()
            return File(dir, "app-release.apk")
        }

        fun uriForUpdateApk(): Uri = Uri.parse("content://$AUTHORITY/$APK_PATH_SEGMENT")
    }

    override fun onCreate(): Boolean = true

    private fun resolveVerifiedApk(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("No context")
        if (uri.authority != AUTHORITY || uri.path != "/$APK_PATH_SEGMENT") {
            throw FileNotFoundException("Unsupported URI: $uri")
        }
        val target = apkFile(ctx)
        val rootCanonical = File(ctx.cacheDir, "updates").canonicalPath
        val targetCanonical = target.canonicalPath
        if (!targetCanonical.startsWith("$rootCanonical${File.separator}") || !target.isFile) {
            throw FileNotFoundException("Update APK not found")
        }
        return target
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only provider")
        val file = resolveVerifiedApk(uri)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = MIME_APK

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolveVerifiedApk(uri)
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
