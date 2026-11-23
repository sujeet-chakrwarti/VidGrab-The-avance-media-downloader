package com.videodownloader.app.data.local

import androidx.room.*
import com.videodownloader.app.data.browser.CaptureKindConverter
import com.videodownloader.app.data.browser.CapturedVideo
import com.videodownloader.app.data.browser.CapturedVideoDao
import com.videodownloader.app.data.model.DownloadStatus
import kotlinx.coroutines.flow.Flow

/**
 * Persisted so the Download Manager can show items as Paused/resumable after the OS
 * kills the app mid-download (§7 "App killed mid-download by the OS").
 * StreamSelection/headers are flattened to JSON strings via Converters for simplicity.
 */
@Entity(tableName = "download_items")
data class DownloadItemEntity(
    @PrimaryKey val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val sourceUrl: String,
    val selectionJson: String,
    val headersJson: String,
    val status: DownloadStatus,
    val progressPercent: Int,
    val speedBytesPerSec: Long,
    val etaSeconds: Long?,
    val finalSizeBytes: Long?,
    val outputFilePath: String?,
    val outputContainer: String,
    val retryCount: Int,
    val errorMessage: String?,
    val createdAtMillis: Long,
)

class Converters {
    @TypeConverter
    fun statusToString(status: DownloadStatus): String = status.name
    @TypeConverter
    fun stringToStatus(value: String): DownloadStatus = DownloadStatus.valueOf(value)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM download_items ORDER BY createdAtMillis DESC")
    fun observeAll(): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE status = :status ORDER BY createdAtMillis DESC")
    fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: DownloadItemEntity)

    @Query("UPDATE download_items SET progressPercent = :progress, speedBytesPerSec = :speed, etaSeconds = :eta WHERE id = :id AND status = 'ACTIVE'")
    suspend fun updateProgress(id: String, progress: Int, speed: Long, eta: Long?)

    @Query("DELETE FROM download_items WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE download_items SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: DownloadStatus)

    // On app relaunch, any item still marked ACTIVE was killed mid-flight -> mark Paused (§7).
    @Query("UPDATE download_items SET status = 'PAUSED' WHERE status = 'ACTIVE'")
    suspend fun markStaleActiveAsPaused()
}

@Database(
    entities = [DownloadItemEntity::class, CapturedVideo::class],
    version = 2,
    exportSchema = false
)
@TypeConverters(Converters::class, CaptureKindConverter::class)
abstract class DownloadDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun capturedVideoDao(): CapturedVideoDao
}
