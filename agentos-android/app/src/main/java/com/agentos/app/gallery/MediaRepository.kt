package com.agentos.app.gallery

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import com.agentos.app.data.AgentDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Gallery albums. ALL/CAMERA/SCREENSHOTS/AGENTOS/VIDEOS come from MediaStore; SCANS are
 *  AgentOS's private OCR captures (CapturedPhotoEntity), which were the only "photos" before. */
enum class Album(val label: String) {
    ALL("All"), AGENTOS("AgentOS"), CAMERA("Camera"), VIDEOS("Videos"), SCREENSHOTS("Screenshots"), SCANS("Scans"),
}

data class MediaItem(
    val key: String,
    val uri: Uri,
    val isVideo: Boolean,
    val dateMillis: Long,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val album: String,
    val displayName: String,
    val sizeBytes: Long,
    /** Set for SCANS (a private file AgentOS owns), null for MediaStore items. */
    val scanId: Long? = null,
    val filePath: String? = null,
)

/**
 * AGENTOS_CAMERA_PLAN.md — reads the phone's photos/videos through MediaStore (no other gallery
 * app involved). Requires READ_MEDIA_IMAGES/VIDEO (API 33+) or READ_EXTERNAL_STORAGE; with
 * Android 14's "selected photos" partial access it returns just what the user allowed.
 */
object MediaRepository {
    fun requiredPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** Full or partial (API 34 "selected photos") access. */
    fun hasAccess(context: Context): Boolean {
        val granted = { p: String -> ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED }
        if (requiredPermissions().any(granted)) return true
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }

    suspend fun load(context: Context, album: Album): List<MediaItem> = withContext(Dispatchers.IO) {
        if (album == Album.SCANS) return@withContext scans(context)
        if (!hasAccess(context)) return@withContext emptyList()
        val items = queryMediaStore(context, album)
        if (album == Album.ALL) (items + scans(context)).sortedByDescending { it.dateMillis } else items
    }

    private fun queryMediaStore(context: Context, album: Album): List<MediaItem> {
        val files = MediaStore.Files.getContentUri("external")
        val projection = buildList {
            add(MediaStore.Files.FileColumns._ID)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.DATE_TAKEN)
                add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                add(MediaStore.MediaColumns.DURATION)
            }
        }.toTypedArray()
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val bucket = MediaStore.MediaColumns.BUCKET_DISPLAY_NAME
        val (selection, args) = when (album) {
            Album.VIDEOS -> "$type = ?" to arrayOf(video.toString())
            Album.AGENTOS -> "($type = ? OR $type = ?) AND $bucket = ?" to arrayOf(image.toString(), video.toString(), "AgentOS")
            Album.CAMERA -> "($type = ? OR $type = ?) AND $bucket = ?" to arrayOf(image.toString(), video.toString(), "Camera")
            Album.SCREENSHOTS -> "$type = ? AND $bucket = ?" to arrayOf(image.toString(), "Screenshots")
            else -> "($type = ? OR $type = ?)" to arrayOf(image.toString(), video.toString())
        }
        val out = ArrayList<MediaItem>()
        context.contentResolver.query(files, projection, selection, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            fun idx(name: String) = c.getColumnIndex(name)
            val iId = idx(MediaStore.Files.FileColumns._ID)
            val iType = idx(type)
            val iAdded = idx(MediaStore.MediaColumns.DATE_ADDED)
            val iTaken = idx(MediaStore.MediaColumns.DATE_TAKEN)
            val iW = idx(MediaStore.MediaColumns.WIDTH)
            val iH = idx(MediaStore.MediaColumns.HEIGHT)
            val iName = idx(MediaStore.MediaColumns.DISPLAY_NAME)
            val iSize = idx(MediaStore.MediaColumns.SIZE)
            val iBucket = idx(bucket)
            val iDur = idx(MediaStore.MediaColumns.DURATION)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val isVideo = c.getInt(iType) == video
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val taken = if (iTaken >= 0 && !c.isNull(iTaken)) c.getLong(iTaken) else 0L
                out += MediaItem(
                    key = "ms:$id",
                    uri = ContentUris.withAppendedId(base, id),
                    isVideo = isVideo,
                    dateMillis = if (taken > 0) taken else c.getLong(iAdded) * 1000L,
                    durationMs = if (iDur >= 0 && !c.isNull(iDur)) c.getLong(iDur) else null,
                    width = if (iW >= 0) c.getInt(iW) else 0,
                    height = if (iH >= 0) c.getInt(iH) else 0,
                    album = if (iBucket >= 0) c.getString(iBucket) ?: "" else "",
                    displayName = c.getString(iName) ?: "",
                    sizeBytes = if (iSize >= 0) c.getLong(iSize) else 0L,
                )
            }
        }
        return out
    }

    private suspend fun scans(context: Context): List<MediaItem> =
        AgentDatabase.get(context).capturedPhotoDao().recent(1_000).mapNotNull { scan ->
            val file = File(scan.filePath)
            if (!file.exists()) return@mapNotNull null
            MediaItem(
                key = "scan:${scan.id}", uri = Uri.fromFile(file), isVideo = false, dateMillis = scan.capturedAt,
                durationMs = null, width = 0, height = 0, album = "Scans", displayName = file.name, sizeBytes = file.length(),
                scanId = scan.id, filePath = scan.filePath,
            )
        }

    /** Deletes an AgentOS-owned private scan. MediaStore items go through Android's own consent
     *  dialog instead (MediaStore.createDeleteRequest, launched by the gallery screen). */
    suspend fun deleteScan(context: Context, item: MediaItem) = withContext(Dispatchers.IO) {
        val id = item.scanId ?: return@withContext
        item.filePath?.let { File(it).delete() }
        AgentDatabase.get(context).capturedPhotoDao().delete(id)
    }

    // ---- thumbnails -------------------------------------------------------------------------

    private val thumbs = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    suspend fun thumbnail(context: Context, item: MediaItem, px: Int = 320): Bitmap? {
        thumbs.get(item.key)?.let { return it }
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                if (item.filePath != null) decodeSampled(item.filePath, px)
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.contentResolver.loadThumbnail(item.uri, Size(px, px), null)
                else null
            }.getOrNull()
        }
        bmp?.let { thumbs.put(item.key, it) }
        return bmp
    }

    /** Full-screen image, downsampled to about [maxPx] on the long edge. */
    suspend fun fullImage(context: Context, item: MediaItem, maxPx: Int = 2400): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = if (item.filePath != null) android.graphics.ImageDecoder.createSource(File(item.filePath))
                else android.graphics.ImageDecoder.createSource(context.contentResolver, item.uri)
                android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val long = maxOf(info.size.width, info.size.height)
                    if (long > maxPx) decoder.setTargetSampleSize((long + maxPx - 1) / maxPx)
                }
            } else {
                item.filePath?.let { decodeSampled(it, maxPx) }
            }
        }.getOrNull()
    }

    private fun decodeSampled(path: String, px: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun forget(item: MediaItem) { thumbs.remove(item.key) }
}
