package com.muse.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 播放历史：每次播放一条，用于"最近播放"和播放统计 */
@Entity(
    tableName = "play_history",
    indices = [Index("playedAt"), Index("songKey")],
)
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "songKey") val songKey: String,
    @ColumnInfo(name = "providerId") val providerId: String,
    @ColumnInfo(name = "playedAt") val playedAt: Long,
    /** 实际播放时长（毫秒），用于判断是否算"完整播放" */
    @ColumnInfo(name = "playedMs") val playedMs: Long,
    @ColumnInfo(name = "completed") val completed: Boolean,
)

/** 我喜欢的音乐 */
@Entity(tableName = "liked_songs")
data class LikedSongEntity(
    @PrimaryKey @ColumnInfo(name = "songKey") val songKey: String,
    @ColumnInfo(name = "likedAt") val likedAt: Long,
)

/** 播放队列快照（持久化以便重启恢复） */
@Entity(tableName = "play_queue")
data class PlayQueueEntity(
    @PrimaryKey @ColumnInfo(name = "songKey") val songKey: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "queuedAt") val queuedAt: Long,
)

/** 搜索历史 */
@Entity(
    tableName = "search_history",
    indices = [Index(value = ["query"], unique = true)],
)
data class SearchHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    @ColumnInfo(name = "searchedAt") val searchedAt: Long,
)
