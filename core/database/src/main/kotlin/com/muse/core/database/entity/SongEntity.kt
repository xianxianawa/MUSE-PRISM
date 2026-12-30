package com.muse.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 歌曲本地缓存/资料库条目。
 * 主键 = EntityRef.key（"provider:song:id"），保证跨 Provider 唯一。
 */
@Entity(
    tableName = "songs",
    indices = [
        Index("albumKey"),
        Index("artistKey"),
        Index("title"),
        Index("isLocal"),
        Index("expiresAt"),
    ],
)
data class SongEntity(
    @PrimaryKey val key: String,
    @ColumnInfo(name = "providerId") val providerId: String,
    @ColumnInfo(name = "remoteId") val remoteId: String,
    val title: String,
    @ColumnInfo(name = "translatedTitle") val translatedTitle: String? = null,
    val artist: String,
    @ColumnInfo(name = "artistKey") val artistKey: String? = null,
    @ColumnInfo(name = "albumKey") val albumKey: String? = null,
    val album: String? = null,
    @ColumnInfo(name = "coverUrl") val coverUrl: String? = null,
    @ColumnInfo(name = "durationMs") val durationMs: Long? = null,
    @ColumnInfo(name = "releaseDate") val releaseDate: String? = null,
    val wiki: String? = null,
    @ColumnInfo(name = "isPreview") val isPreview: Boolean = false,
    /** 本地文件路径；在线歌曲为 null */
    @ColumnInfo(name = "localPath") val localPath: String? = null,
    /** 本地文件的 MediaStore content:// Uri；scoped storage 下播放必须用它（file:// 会 EACCES） */
    @ColumnInfo(name = "contentUri") val contentUri: String? = null,
    @ColumnInfo(name = "isLocal") val isLocal: Boolean = false,
    /** 本地文件的修改时间，用于增量扫描 */
    @ColumnInfo(name = "localModified") val localModified: Long? = null,
    /** 在线元数据缓存过期时间；null 表示永不过期（本地） */
    @ColumnInfo(name = "expiresAt") val expiresAt: Long? = null,
    @ColumnInfo(name = "updatedAt") val updatedAt: Long,
)

/**
 * 在线歌曲（core:model.Song）→ Room 实体。播放在线歌曲前必须入库：
 * LyricsRepository / PlayHistoryRecorder 等都通过 songs 表按 key 查元数据。
 */
fun com.muse.core.model.Song.toEntity(now: Long = System.currentTimeMillis(), ttlMs: Long = 7L * 24 * 3600 * 1000): SongEntity {
    val kind = ref.kind.name.lowercase()
    return SongEntity(
        key = "${ref.providerId}:$kind:${ref.id}",
        providerId = ref.providerId,
        remoteId = ref.id,
        title = title,
        translatedTitle = translatedTitle,
        artist = artist,
        artistKey = artists.firstOrNull()?.let { "${ref.providerId}:artist:${it.id}" },
        albumKey = albumId?.let { "${ref.providerId}:album:$it" },
        album = album,
        coverUrl = coverUrl,
        durationMs = durationMs,
        releaseDate = releaseDate,
        wiki = wiki,
        isPreview = isPreview,
        expiresAt = now + ttlMs,
        updatedAt = now,
    )
}
