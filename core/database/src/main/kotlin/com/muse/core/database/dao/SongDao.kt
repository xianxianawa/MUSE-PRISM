package com.muse.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.muse.core.database.entity.AlbumEntity
import com.muse.core.database.entity.ArtistEntity
import com.muse.core.database.entity.SongEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SongDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(song: SongEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(songs: List<SongEntity>)

    @Query("SELECT * FROM songs WHERE `key` = :key")
    suspend fun getByKey(key: String): SongEntity?

    @Query("SELECT * FROM songs WHERE `key` IN (:keys)")
    suspend fun getByKeys(keys: List<String>): List<SongEntity>

    @Query("SELECT * FROM songs WHERE isLocal = 1 ORDER BY title COLLATE NOCASE")
    fun observeLocal(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE albumKey = :albumKey ORDER BY title COLLATE NOCASE")
    suspend fun getByAlbum(albumKey: String): List<SongEntity>

    @Query("SELECT * FROM songs WHERE artistKey = :artistKey ORDER BY title COLLATE NOCASE")
    suspend fun getByArtist(artistKey: String): List<SongEntity>

    @Query(
        "SELECT * FROM songs WHERE title LIKE '%' || :query || '%' " +
            "OR artist LIKE '%' || :query || '%' ORDER BY isLocal DESC, title COLLATE NOCASE LIMIT 100",
    )
    suspend fun searchLocal(query: String): List<SongEntity>

    /** 增量扫描：获取所有本地歌曲的 key→修改时间映射 */
    @Query("SELECT `key`, localModified FROM songs WHERE isLocal = 1")
    suspend fun getLocalModifiedMap(): List<LocalModifiedRow>

    @Query("DELETE FROM songs WHERE isLocal = 1 AND `key` NOT IN (:aliveKeys)")
    suspend fun deleteMissingLocal(aliveKeys: List<String>)

    @Query("DELETE FROM songs WHERE isLocal = 0 AND expiresAt IS NOT NULL AND expiresAt < :now")
    suspend fun purgeExpiredCache(now: Long): Int

    @Query("DELETE FROM songs WHERE isLocal = 0")
    suspend fun clearOnlineCache(): Int

    @Query("SELECT COUNT(*) FROM songs WHERE isLocal = 1")
    fun observeLocalCount(): Flow<Int>

    @Transaction
    suspend fun syncLocal(songs: List<SongEntity>, now: Long) {
        upsertAll(songs)
        val alive = songs.map { it.key }
        deleteMissingLocal(alive)
    }
}

/** 投影查询用 */
data class LocalModifiedRow(
    val key: String,
    @androidx.room.ColumnInfo(name = "localModified") val localModified: Long?,
)

@Dao
interface MetadataDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlbums(albums: List<AlbumEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArtists(artists: List<ArtistEntity>)

    @Query("SELECT * FROM albums WHERE `key` = :key")
    suspend fun getAlbum(key: String): AlbumEntity?

    @Query("SELECT * FROM artists WHERE `key` = :key")
    suspend fun getArtist(key: String): ArtistEntity?

    @Query("DELETE FROM albums WHERE expiresAt IS NOT NULL AND expiresAt < :now")
    suspend fun purgeExpiredAlbums(now: Long): Int

    @Query("DELETE FROM artists WHERE expiresAt IS NOT NULL AND expiresAt < :now")
    suspend fun purgeExpiredArtists(now: Long): Int
}
