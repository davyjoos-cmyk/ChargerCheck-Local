package be.chargercheck.local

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

/** Geeft andere apps leesrechten op één bestand uit de deelmap: het jaaroverzicht of een gedownloade update. */
class ShareProvider : ContentProvider() {

    override fun onCreate() = true

    override fun getType(uri: Uri): String =
        if (uri.lastPathSegment.orEmpty().endsWith(".apk")) APK_TYPE else "image/png"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?
    ): Cursor {
        val file = file(uri)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            })
        }
    }

    private fun file(uri: Uri): File {
        // Alleen de laatste padnaam telt, dus buiten de deelmap komen kan niet.
        val file = File(folder(context!!), File(uri.lastPathSegment ?: "").name)
        if (!file.isFile) throw FileNotFoundException(uri.toString())
        return file
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

    companion object {
        const val APK_TYPE = "application/vnd.android.package-archive"

        fun folder(context: Context): File = File(context.cacheDir, "share").apply { mkdirs() }

        fun uri(context: Context, file: File): Uri =
            Uri.parse("content://${context.packageName}.share/${file.name}")
    }
}
