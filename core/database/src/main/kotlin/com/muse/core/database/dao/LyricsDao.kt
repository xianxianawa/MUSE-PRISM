package com.muse.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.muse.core.database.entity.LyricsCacheEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LyricsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LyricsCacheEntity)

    @Query("SELECT * FROM lyrics_cache WHERE songKey = :songKey")
    suspend fun get(songKey: String): LyricsCacheEntity?

    @Query("SELECT * FROM lyrics_cache WHERE songKey = :songKey")
    fun observe(songKey: String): Flow<LyricsCacheEntity?>

    /** 只更新校准偏移，保留原始 LRC 和来源 */
    @Query("UPDATE lyrics_cache SET offsetMs = :offsetMs, updatedAt = :now WHERE songKey = :songKey")
    suspend fun updateOffset(songKey: String, offsetMs: Long, now: Long): Int

    @Query("DELETE FROM lyrics_cache WHERE updatedAt < :before")
    suspend fun purgeOlderThan(before: Long): Int

    @Query("DELETE FROM lyrics_cache WHERE providerId = :providerId")
    suspend fun clearProvider(providerId: String): Int
}
