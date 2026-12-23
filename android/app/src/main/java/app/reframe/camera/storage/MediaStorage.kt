package app.reframe.camera.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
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

    fun formatBytesMb(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val mb = safe / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
            mb >= 100.0 -> String.format(Locale.US, "%.0f MB", mb)
            mb >= 10.0 -> String.format(Locale.US, "%.1f MB", mb)
            mb >= 0.1 -> String.format(Locale.US, "%.1f MB", mb)
            else -> String.format(Locale.US, "%.0f KB", (safe / 1024.0).coerceAtLeast(0.0))
        }
    }

    fun getAvailableStorageBytes(context: Context): Long {
        return try {
            val target = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
            val path = if (target.exists()) target.absolutePath else context.filesDir.absolutePath
            StatFs(path).availableBytes
        } catch (_: Throwable) {
            try {
                StatFs(context.filesDir.absolutePath).availableBytes
            } catch (_: Throwable) {
                0L
            }
        }
    }

    fun estimatePhotoSizeBytes(
        ext: String,
        width: Int,
        height: Int,
        jpegQuality: Int
    ): Long {
        val pixels = width.coerceAtLeast(640).toLong() * height.coerceAtLeast(480).toLong()
        return when (ext.lowercase(Locale.US)) {
            "dng" -> (pixels * 2L).coerceAtLeast(6_000_000L) // ~16-bit packed sensor RAW estimate
            "png" -> (pixels * 1.45).toLong().coerceAtLeast(2_000_000L)
            "heic" -> {
                val qScale = (jpegQuality.coerceIn(85, 100) / 96.0)
                (pixels * 0.22 * qScale).toLong().coerceAtLeast(500_000L)
            }
            else -> {
                val qScale = (jpegQuality.coerceIn(85, 100) / 96.0)
                (pixels * 0.36 * qScale).toLong().coerceAtLeast(800_000L)
            }
        }
    }

    fun estimateRemainingShots(freeBytes: Long, estimatedShotBytes: Long): Int {
        if (freeBytes <= 0L || estimatedShotBytes <= 0L) return 0
        return (freeBytes / estimatedShotBytes).coerceIn(0L, 99_999L).toInt()
    }

    fun estimateRemainingVideoSeconds(freeBytes: Long, bitrateMbps: Int): Long {
        if (freeBytes <= 0L) return 0L
        val bytesPerSec = (bitrateMbps.coerceIn(10, 200) * 1_000_000.0) / 8.0
        return (freeBytes / bytesPerSec).toLong().coerceAtLeast(0L)
    }

    fun formatDurationShort(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val hours = s / 3600L
        val mins = (s % 3600L) / 60L
        val secs = s % 60L
        return when {
            hours >= 10L -> "${hours}h"
            hours >= 1L -> "${hours}h ${String.format(Locale.US, "%02d", mins)}m"
            mins >= 1L -> "${mins}m"
            else -> "${secs}s"
        }
    }

    fun sanitizePrefix(raw: String): String {
        val cleaned = raw.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9_-]"), "")
        return if (cleaned.isNotEmpty()) cleaned.take(12) else "RF"
    }

    /** Clean, short photo name e.g. RF_1222_205254_1x.jpg */
    fun photoFileName(prefix: String, lensLabel: String, ext: String): String {
        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
        val safeLens = lensLabel
            .replace("×", "x")
            .replace(" ", "")
            .replace(Regex("[^a-zA-Z0-9.]"), "")
            .ifBlank { "1x" }
        val safePrefix = sanitizePrefix(prefix)
        return "${safePrefix}_${stamp}_${safeLens}.${ext.lowercase(Locale.US)}"
    }

    /** Clean, short video name e.g. RF_1222_205254_4K30_LOG.mp4 or RF_1222_205254_4K30.mp4 */
    fun videoFileName(prefix: String, presetLabel: String, fps: Int, profileLabel: String): String {
        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
        val safeRes = presetLabel
            .replace(" OG", "")
            .replace(" ", "")
            .replace(":", "")
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .ifBlank { "VID" }
        val safeProfile = profileLabel
            .replace("-", "")
            .replace(" ", "")
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .uppercase(Locale.US)
        val profileSuffix = if (safeProfile.isBlank() || safeProfile == "709" || safeProfile == "REC709" || safeProfile == "STD") {
            ""
        } else {
            "_$safeProfile"
        }
        val safePrefix = sanitizePrefix(prefix)
        return "${safePrefix}_${stamp}_${safeRes}${fps}${profileSuffix}.mp4"
    }

    /** Converts a raw JPEG byte array to lossless upright PNG bytes (respecting EXIF orientation). */
    fun transcodeJpegToPng(jpegBytes: ByteArray, rotationDeg: Int = 0): ByteArray? {
        return try {
            val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return null
            val oriented = if (rotationDeg % 360 != 0) {
                val m = Matrix().apply { postRotate(rotationDeg.toFloat()) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
                if (rotated !== decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }
            val out = ByteArrayOutputStream(jpegBytes.size * 2)
            oriented.compress(Bitmap.CompressFormat.PNG, 100, out)
            oriented.recycle()
            out.toByteArray()
        } catch (_: Throwable) {
            null
        }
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

    fun createTempVideoFile(
        context: Context,
        prefix: String = "RF",
        presetLabel: String = "VIDEO",
        fps: Int = 30,
        profileLabel: String = "709"
    ): File {
        val dir = File(context.cacheDir, "reframe_clips").apply { if (!exists()) mkdirs() }
        return File(dir, videoFileName(prefix, presetLabel, fps, profileLabel))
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
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        } else {
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        }
        val args = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf("%DCIM/Reframe%")
        } else {
            arrayOf("RF_%", "REFRAME_%")
        }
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
