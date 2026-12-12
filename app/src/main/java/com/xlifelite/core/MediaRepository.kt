package com.xlifelite.core

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地照片/视频仓库。
 *
 * 文件保存在应用专属外部目录，卸载 App 时会被系统清理；
 * 不需要 READ/WRITE_EXTERNAL_STORAGE 权限，分享时通过 FileProvider 授权。
 */
object MediaRepository {

    data class MediaItem(
        val file: File,
        val isVideo: Boolean,
        val modifiedAt: Long,
    )

    private const val PHOTO_PREFIX = "XLIFE_IMG_"
    private const val VIDEO_PREFIX = "XLIFE_VID_"

    fun pictureDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: File(context.filesDir, "Pictures")
        return File(base, "Xlife").apply { mkdirs() }
    }

    fun movieDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: File(context.filesDir, "Movies")
        return File(base, "Xlife").apply { mkdirs() }
    }

    fun newVideoFile(context: Context): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return File(movieDir(context), "${VIDEO_PREFIX}${stamp}.mp4")
    }

    /**
     * 保存照片。rotationDegrees 会应用到写出的 JPEG，保证“所见即所得”。
     */
    fun savePhoto(context: Context, bitmap: Bitmap, rotationDegrees: Int): File? {
        return try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val file = File(pictureDir(context), "${PHOTO_PREFIX}${stamp}.jpg")
            val normalized = ((rotationDegrees % 360) + 360) % 360
            val output = if (normalized == 0) {
                bitmap
            } else {
                val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            }
            try {
                FileOutputStream(file).use { stream ->
                    output.compress(Bitmap.CompressFormat.JPEG, 93, stream)
                }
            } finally {
                if (output !== bitmap) output.recycle()
            }
            file
        } catch (_: Exception) {
            null
        }
    }

    fun list(context: Context): List<MediaItem> {
        val items = ArrayList<MediaItem>()
        pictureDir(context).listFiles()?.forEach { file ->
            if (file.isFile && file.extension.equals("jpg", true)) {
                items += MediaItem(file, isVideo = false, modifiedAt = file.lastModified())
            }
        }
        movieDir(context).listFiles()?.forEach { file ->
            if (file.isFile && file.extension.equals("mp4", true)) {
                items += MediaItem(file, isVideo = true, modifiedAt = file.lastModified())
            }
        }
        return items.sortedByDescending { it.modifiedAt }
    }

    fun delete(item: MediaItem): Boolean = runCatching { item.file.delete() }.getOrDefault(false)

    fun uri(context: Context, file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
    }

    fun open(context: Context, item: MediaItem) {
        val mime = if (item.isVideo) {
            "video/mp4"
        } else {
            MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(item.file.extension.lowercase(Locale.US))
                ?: "image/jpeg"
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri(context, item.file), mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(Intent.createChooser(intent, "打开文件"))
        } catch (_: Exception) {
            Toast.makeText(context, "没有可以打开该文件的应用", Toast.LENGTH_SHORT).show()
        }
    }
}
