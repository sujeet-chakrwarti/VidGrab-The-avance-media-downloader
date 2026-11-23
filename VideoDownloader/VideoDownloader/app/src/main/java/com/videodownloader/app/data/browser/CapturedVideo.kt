package com.videodownloader.app.data.browser

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * Kind of captured media — determines routing and dedup key.
 */
enum class CaptureKind {
    HLS, DASH, FILE, AUDIO, PAGE
}

/**
 * Room entity for the `detected_videos` table (§3.4).
 *
 * Each row is one unique capture identified by [key].
 * Headers are stored encrypted at rest (§3.8) via [HeaderEncryption].
 */
@Entity(
    tableName = "detected_videos",
    indices = [
        Index(value = ["key"], unique = true),
        Index(value = ["pageUrl"]),
        Index(value = ["firstSeen"]),
    ]
)
data class CapturedVideo(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    /** Dedup key: stripped URL for media, page URL for PAGE (§3.4). */
    val key: String,

    /** Top-frame page URL (without fragment) where this was detected. */
    val pageUrl: String,

    /** Human-readable title: og:title > document.title > "Video from {host}". */
    val pageTitle: String?,

    /** Host extracted from the media or page URL. */
    val host: String,

    /** Capture type. */
    val kind: CaptureKind,

    /** The actual media/manifest/page URL. */
    val url: String,

    /**
     * AES-256-GCM encrypted JSON of request headers (Cookie, Authorization, etc.).
     * Encrypted with AndroidKeyStore alias `vidgrab_headers` (§3.8).
     * Null when no sensitive headers were present.
     */
    val headersEnc: String?,

    /** Poster/thumbnail URL from og:image or <video poster>. */
    val posterUrl: String?,

    /** Duration in milliseconds from <video>.duration, or null. */
    val durationMs: Long?,

    /** Content-Length or Content-Range total, or null. */
    val sizeBytes: Long?,

    /** True when navigator.requestMediaKeySystemAccess was detected. */
    val drm: Boolean = false,

    /** Whether the user has viewed this capture in the Detected tab. */
    val seen: Boolean = false,

    /** Epoch millis when first captured. */
    val firstSeen: Long = System.currentTimeMillis(),

    /** Epoch millis of the last dedup hit or header refresh. */
    val lastSeen: Long = System.currentTimeMillis(),
)

/**
 * Type converters for the [CaptureKind] enum.
 */
class CaptureKindConverter {
    @TypeConverter
    fun fromKind(kind: CaptureKind): String = kind.name

    @TypeConverter
    fun toKind(value: String): CaptureKind = CaptureKind.valueOf(value)
}

/**
 * DAO for [CapturedVideo] — queries for page group counts, cleanup, dedup, etc.
 */
@Dao
interface CapturedVideoDao {

    // ── Observe ──────────────────────────────────────────────────────

    /** All captures, newest first (Detected tab). */
    @Query("SELECT * FROM detected_videos ORDER BY lastSeen DESC")
    fun observeAll(): Flow<List<CapturedVideo>>

    /** Captures whose page group matches [pageUrl], for the browser icon count. */
    @Query("SELECT * FROM detected_videos WHERE pageUrl = :pageUrl ORDER BY lastSeen DESC")
    fun observeByPageUrl(pageUrl: String): Flow<List<CapturedVideo>>

    /** Count of unseen captures (Detected tab badge). */
    @Query("SELECT COUNT(*) FROM detected_videos WHERE seen = 0")
    fun observeUnseenCount(): Flow<Int>

    /** Count of captures for a page group (browser download icon). */
    @Query("SELECT COUNT(*) FROM detected_videos WHERE pageUrl = :pageUrl")
    suspend fun countByPageUrl(pageUrl: String): Int

    /** Total capture count across all page groups. */
    @Query("SELECT COUNT(*) FROM detected_videos")
    suspend fun countAll(): Int

    // ── Insert / Update ──────────────────────────────────────────────

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(video: CapturedVideo): Long

    @Update
    suspend fun update(video: CapturedVideo)

    /** Find an existing capture by its dedup key. */
    @Query("SELECT * FROM detected_videos WHERE `key` = :key LIMIT 1")
    suspend fun findByKey(key: String): CapturedVideo?

    /**
     * Upsert: if the key exists, refresh headersEnc and lastSeen; otherwise insert.
     * Returns the row id.
     */
    @Transaction
    suspend fun upsertCapture(video: CapturedVideo): Long {
        val existing = findByKey(video.key)
        return if (existing != null) {
            update(
                existing.copy(
                    headersEnc = video.headersEnc,
                    lastSeen = System.currentTimeMillis(),
                    pageTitle = video.pageTitle ?: existing.pageTitle,
                    posterUrl = video.posterUrl ?: existing.posterUrl,
                    durationMs = video.durationMs ?: existing.durationMs,
                    sizeBytes = video.sizeBytes ?: existing.sizeBytes,
                    drm = video.drm || existing.drm,
                )
            )
            existing.id
        } else {
            insertIgnore(video)
        }
    }

    // ── Delete / Cleanup ─────────────────────────────────────────────

    @Query("DELETE FROM detected_videos WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Remove captures older than 7 days (§3.4). */
    @Query("DELETE FROM detected_videos WHERE firstSeen < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    /** Remove the oldest captures for a page group beyond the limit of 30 (§3.4). */
    @Query("""
        DELETE FROM detected_videos WHERE id IN (
            SELECT id FROM detected_videos
            WHERE pageUrl = :pageUrl
            ORDER BY lastSeen DESC
            LIMIT -1 OFFSET :limit
        )
    """)
    suspend fun trimPageGroup(pageUrl: String, limit: Int = 30)

    /** Remove the oldest captures beyond the global limit of 200 (§3.4). */
    @Query("""
        DELETE FROM detected_videos WHERE id IN (
            SELECT id FROM detected_videos
            ORDER BY lastSeen DESC
            LIMIT -1 OFFSET :limit
        )
    """)
    suspend fun trimGlobal(limit: Int = 200)

    /** Mark all captures as seen (when the Detected tab is opened). */
    @Query("UPDATE detected_videos SET seen = 1 WHERE seen = 0")
    suspend fun markAllSeen()

    /** Mark captures for a page group as DRM-protected (§3.3). */
    @Query("UPDATE detected_videos SET drm = 1 WHERE pageUrl = :pageUrl")
    suspend fun markDrm(pageUrl: String)

    /** Delete fallback PAGE captures for a page group (§3.3: a later real capture replaces it). */
    @Query("DELETE FROM detected_videos WHERE pageUrl = :pageUrl AND kind = 'PAGE' AND `key` = pageUrl")
    suspend fun deleteFallbackPages(pageUrl: String)

    /** Check if a page group has any HLS/DASH/FILE/AUDIO capture. */
    @Query("SELECT COUNT(*) FROM detected_videos WHERE pageUrl = :pageUrl AND kind != 'PAGE'")
    suspend fun countNonPageCaptures(pageUrl: String): Int
}
