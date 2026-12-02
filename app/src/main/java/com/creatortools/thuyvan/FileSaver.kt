package com.creatortools.thuyvan

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Lưu file xuất ra (mô hình thô, JPG đã nhúng) vào Download/ThuyVanHocMay. */
object FileSaver {
    const val DIR = "ThuyVanHocMay"

    fun save(ctx: Context, rawName: String, mime: String, bytes: ByteArray): String {
        val name = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val r = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DIR")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("không tạo được file")
            try {
                r.openOutputStream(uri)?.use { it.write(bytes) } ?: error("không mở được file để ghi")
            } catch (e: Exception) {
                r.delete(uri, null, null); throw e
            }
            values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            r.update(uri, values, null, null)
            "${Environment.DIRECTORY_DOWNLOADS}/$DIR/$name"
        } else {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), DIR).apply { mkdirs() }
            val f = File(dir, name); f.writeBytes(bytes); f.absolutePath
        }
    }
}
