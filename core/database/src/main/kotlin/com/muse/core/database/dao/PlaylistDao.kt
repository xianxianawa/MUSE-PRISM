package com.muse.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.muse.core.database.entity.PlaylistEntity
import com.muse.core.database.entity.PlaylistTrackEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(playlist: PlaylistEntity)

    @Query("SELECT * FROM playlists WHERE `key` = :key")
    suspend fun get(key: String): PlaylistEntity?

    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE isMine = 1 ORDER BY updatedAt DESC")
    fun observeMine(): Flow<List<PlaylistEntity>>

    @Query("DELETE FROM playlists WHERE `key` = :key")
    suspend fun delete(key: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTracks(tracks: List<PlaylistTrackEntity>)

    @Query("DELETE FROM playlist_tracks WHERE playlistKey = :playlistKey")
    suspend fun clearTracks(playlistKey: String)

    @Query("SELECT songKey FROM playlist_tracks WHERE playlistKey = :playlistKey ORDER BY position")
    suspend fun getTrackKeys(playlistKey: String): List<String>
}

/** 整体替换歌单曲目（非原子：先清后加，调用方在事务中调用或接受中间态） */
suspend fun PlaylistDao.replaceTracks(playlistKey: String, songKeys: List<String>) {
    clearTracks(playlistKey)
    addTracks(songKeys.mapIndexed { i, k -> PlaylistTrackEntity(playlistKey = playlistKey, songKey = k, position = i) })
}

/** 删除歌单及其所有曲目关联 */
suspend fun PlaylistDao.deletePlaylistWithTracks(playlistKey: String) {
    clearTracks(playlistKey)
    delete(playlistKey)
}