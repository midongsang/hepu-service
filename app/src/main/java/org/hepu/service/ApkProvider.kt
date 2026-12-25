package org.hepu.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** 只读 ContentProvider：把 files/updates/ 里的 APK 以 content:// 交给系统安装器（targetSdk 24+ 不能暴露 file://）。 */
class ApkProvider : ContentProvider() {

    private fun fileFor(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException("缺少文件名")
        if (!RepoParser.SAFE_FILE.matches(name) || !name.endsWith(".apk")) throw FileNotFoundException("非法文件名：$name")
        val ctx = context ?: throw FileNotFoundException("provider 未初始化")
        val f = File(File(ctx.filesDir, "updates"), name)
        if (!f.isFile) throw FileNotFoundException("文件不存在：$name")
        return f
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("只读")
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val f = fileFor(uri)
        val c = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        c.addRow(arrayOf<Any>(f.name, f.length()))
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("只读")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("只读")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("只读")

    companion object {
        const val AUTHORITY = "org.hepu.service.apk"
        fun uriFor(apk: File): Uri = Uri.parse("content://$AUTHORITY/${apk.name}")
    }
}
