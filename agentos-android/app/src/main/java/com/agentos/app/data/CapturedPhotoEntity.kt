package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * One real camera_ocr capture, persisted so it's viewable after the fact — previously the
 * captured JPEG bytes were decoded, OCR'd, and discarded with nothing saved anywhere (see
 * PhotoStore.kt). `filePath` points into app-private storage (`filesDir/photos/`), not
 * MediaStore/the shared system gallery — consistent with the rest of this codebase's "AgentOS
 * is the OS, nothing routes through another app's UI" pattern (native Jamendo/Pixabay
 * playback instead of opening another player, etc.).
 */
@Entity(tableName = "captured_photo")
data class CapturedPhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val filePath: String,
    val capturedAt: Long,
    // First ~100 chars of the OCR'd text, or blank if OCR found nothing/failed — shown as a
    // caption in the gallery grid so a photo is identifiable without opening it full-screen.
    val ocrPreview: String,
)

@Dao
interface CapturedPhotoDao {
    @Insert
    suspend fun insert(photo: CapturedPhotoEntity): Long

    @Query("SELECT * FROM captured_photo ORDER BY capturedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<CapturedPhotoEntity>

    /** Gallery delete of a private OCR scan (AGENTOS_CAMERA_PLAN.md). */
    /** Debug harness only: captures in a time window, for removing test duplicates. */
    @Query("SELECT * FROM captured_photo WHERE capturedAt BETWEEN :fromMillis AND :toMillis ORDER BY capturedAt ASC")
    suspend fun between(fromMillis: Long, toMillis: Long): List<CapturedPhotoEntity>

    @Query("DELETE FROM captured_photo WHERE id = :id")
    suspend fun delete(id: Long)
}
