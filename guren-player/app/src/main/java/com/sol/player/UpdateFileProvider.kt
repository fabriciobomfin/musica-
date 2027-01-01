package com.sol.player

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Serve o APK baixado ao instalador do Android, sem AndroidX.
 * 2.3.0: o APK conferido mora em filesDir/updates (o cache pode
 * ser limpo pelo sistema antes de ele confirmar); cacheDir segue
 * como reserva para instalações pendentes de versões anteriores.
 * Só expõe arquivos dessas pastas, pelo nome.
 */
class UpdateFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.multiplayer.app.updateprovider"
    }

    private fun fileFor(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException("sem nome")
        if (name.contains("/") || name.contains("..")) {
            throw FileNotFoundException("nome inválido")
        }
        val ctx = context ?: throw FileNotFoundException("sem contexto")
        val inFiles = File(File(ctx.filesDir, "updates"), name)
        if (inFiles.exists()) return inFiles
        return File(File(ctx.cacheDir, "updates"), name)
    }

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = fileFor(uri)
        if (!file.exists()) throw FileNotFoundException(file.name)
        return ParcelFileDescriptor.open(
            file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String =
        "application/vnd.android.package-archive"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val file = fileFor(uri)
        val cursor = MatrixCursor(
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        cursor.addRow(arrayOf<Any>(file.name, file.length()))
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, s: String?,
        a: Array<out String>?
    ): Int = 0
}
