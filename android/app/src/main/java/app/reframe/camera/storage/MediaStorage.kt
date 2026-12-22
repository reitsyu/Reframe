package app.reframe.camera.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedMediaItem(
    val uri: Uri,
    val name: String,
    val isVideo: Boolean,
    val mimeType: String,
    val dateAddedSec: Long
)

object MediaStorage {
    private const val RELATIVE_ALBUM = "DCIM/Reframe"

    fun timestampName(prefix: String, ext: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return "${prefix}_${stamp}.${ext}"
    }

    fun saveBytes(
        context: Context,
        bytes: ByteArray,
        displayName: String,
        mimeType: String
    ): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_ALBUM)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                    "Reframe"
                )
                if (!dir.exists()) dir.mkdirs()
                put(MediaStore.MediaColumns.DATA, File(dir, displayName).absolutePath)
            }
        }

        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }

    fun createOutputStreamUri(
        context: Context,
        displayName: String,
        mimeType: String,
        isVideo: Boolean
    ): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_ALBUM)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                    "Reframe"
                )
                if (!dir.exists()) dir.mkdirs()
                put(MediaStore.MediaColumns.DATA, File(dir, displayName).absolutePath)
            }
        }
        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        return context.contentResolver.insert(collection, values)
    }

    fun finalizePendingUri(context: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            try {
                context.contentResolver.update(uri, values, null, null)
            } catch (_: Exception) {
                // ignore
            }
        }
    }

    fun createTempVideoFile(context: Context): File {
        val dir = File(context.cacheDir, "reframe_clips").apply { if (!exists()) mkdirs() }
        return File(dir, timestampName("REFRAME", "mp4"))
    }

    fun moveTempVideoToGallery(context: Context, tempFile: File): Uri? {
        if (!tempFile.exists() || tempFile.length() == 0L) return null
        val displayName = tempFile.name
        val uri = createOutputStreamUri(context, displayName, "video/mp4", isVideo = true) ?: return null
        return try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                tempFile.inputStream().use { input -> input.copyTo(out) }
            }
            finalizePendingUri(context, uri)
            tempFile.delete()
            uri
        } catch (_: Exception) {
            context.contentResolver.delete(uri, null, null)
            null
        }
    }

    fun loadRecentReframeMedia(context: Context, limit: Int = 20): List<SavedMediaItem> {
        val items = mutableListOf<SavedMediaItem>()
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_ADDED
        )
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("REFRAME_%")
        val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        listOf(
            Pair(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false),
            Pair(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        ).forEach { (uri, isVideo) ->
            try {
                resolver.query(uri, projection, selection, args, sort)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                    while (cursor.moveToNext() && items.size < limit * 2) {
                        val id = cursor.getLong(idCol)
                        items.add(
                            SavedMediaItem(
                                uri = ContentUris.withAppendedId(uri, id),
                                name = cursor.getString(nameCol) ?: "Reframe",
                                isVideo = isVideo,
                                mimeType = cursor.getString(mimeCol) ?: if (isVideo) "video/mp4" else "image/jpeg",
                                dateAddedSec = cursor.getLong(dateCol)
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                // ignore query failure on restricted scope
            }
        }
        return items.sortedByDescending { it.dateAddedSec }.take(limit)
    }

    fun decodeThumbnail(context: Context, uri: Uri, maxDim: Int = 256): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(uri, android.util.Size(maxDim, maxDim), null)
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
