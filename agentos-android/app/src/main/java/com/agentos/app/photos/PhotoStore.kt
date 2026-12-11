package com.agentos.app.photos

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.CapturedPhotoEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Persists a real camera_ocr capture's JPEG bytes to app-private storage and records it in
 * Room, so it's viewable later — see CapturedPhotoEntity's kdoc for why app-private storage
 * rather than MediaStore. Read side (ViewPhotosExecutor) queries the same Room table.
 */
object PhotoStore {
    private const val PHOTOS_DIR = "photos"

    suspend fun save(appContext: Context, jpegBytes: ByteArray, ocrPreview: String): CapturedPhotoEntity =
        withContext(Dispatchers.IO) {
            val dir = File(appContext.filesDir, PHOTOS_DIR).apply { mkdirs() }
            val capturedAt = System.currentTimeMillis()
            val file = File(dir, "${capturedAt}_${UUID.randomUUID()}.jpg")
            file.writeBytes(jpegBytes)

            val entity = CapturedPhotoEntity(
                filePath = file.absolutePath,
                capturedAt = capturedAt,
                ocrPreview = ocrPreview.take(100),
            )
            val id = AgentDatabase.get(appContext).capturedPhotoDao().insert(entity)
            entity.copy(id = id)
        }

    suspend fun recent(appContext: Context, limit: Int = 24): List<CapturedPhotoEntity> =
        withContext(Dispatchers.IO) {
            AgentDatabase.get(appContext).capturedPhotoDao().recent(limit)
        }
}
