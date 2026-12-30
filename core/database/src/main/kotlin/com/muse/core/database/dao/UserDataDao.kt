package com.muse.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.muse.core.database.entity.LikedSongEntity
import com.muse.core.database.entity.PlayHistoryEntity
import com.muse.core.database.entity.PlayQueueEntity
import com.muse.core.database.entity.SearchHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDataDao {
    // ---- 播放历史 ----
    @Insert
    suspend fun addHistory(entry: PlayHistoryEntity)

    @Query("SELECT songKey FROM play_history ORDER BY playedAt DESC LIMIT :limit")
    fun observeRecentSongKeys(limit: Int): Flow<List<String>>

    @Query("DELETE FROM play_history WHERE playedAt < :before")
    suspend fun purgeHistoryBefore(before: Long): Int

    @Query("DELETE FROM play_history")
    suspend fun clearHistory()

    // ---- 喜欢的音乐 ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun like(entry: LikedSongEntity)

    @Query("DELETE FROM liked_songs WHERE songKey = :songKey")
    suspend fun unlike(songKey: String)

    @Query("SELECT songKey FROM liked_songs ORDER BY likedAt DESC")
    fun observeLikedKeys(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM liked_songs WHERE songKey = :songKey)")
    fun observeIsLiked(songKey: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM liked_songs WHERE songKey = :songKey)")
    suspend fun isLiked(songKey: String): Boolean

    // ---- 播放队列 ----
    @Query("SELECT songKey FROM play_queue ORDER BY position")
    suspend fun getQueue(): List<String>

    @Query("DELETE FROM play_queue")
    suspend fun clearQueue()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueue(entries: List<PlayQueueEntity>)

    @androidx.room.Transaction
    suspend fun saveQueue(songKeys: List<String>, now: Long) {
        clearQueue()
        insertQueue(songKeys.mapIndexed { i, k -> PlayQueueEntity(k, i, now) })
    }

    // ---- 搜索历史 ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addSearch(entry: SearchHistoryEntity)

    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC LIMIT :limit")
    fun observeSearchHistory(limit: Int): Flow<List<SearchHistoryEntity>>

    @Query("DELETE FROM search_history WHERE `query` = :query")
    suspend fun deleteSearch(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()
}
