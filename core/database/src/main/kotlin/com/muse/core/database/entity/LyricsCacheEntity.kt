package com.muse.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 歌词缓存（规范 §九 LyricsCache）。
 *
 * 一首歌一条记录：存原始 LRC 文本而非解析后的结构，便于换解析器/补校准后重新解析。
 * 手动校准 offsetMs 单独存，不写回原始文本（不修改来源内容）。
 */
@Entity(
    tableName = "lyrics_cache",
    indices = [Index("providerId"), Index("updatedAt")],
)
data class LyricsCacheEntity(
    /** SongEntity.key */
    @PrimaryKey val songKey: String,
    @ColumnInfo(name = "providerId") val providerId: String,
    /** 来源标识：本地文件名 / Provider ID / "manual" */
    val source: String,
    /** 原始 LRC 文本；null 表示已确认无歌词（负缓存） */
    @ColumnInfo(name = "rawLrc") val rawLrc: String?,
    /** 解析出的 timing，避免每次重新解析才知道类型 */
    val timing: String,
    /** 用户手动校准偏移（ms），正值延后 */
    @ColumnInfo(name = "offsetMs") val offsetMs: Long = 0,
    @ColumnInfo(name = "updatedAt") val updatedAt: Long,
)
