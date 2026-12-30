package com.muse.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 歌单-歌曲关联（多对多，保留顺序）。
 * (playlistKey, songKey) 唯一约束；不用 Room 的 primaryKeys 复合主键——
 * KSP 2.0.21 + Room 2.7 下复合主键 Entity 作为 DAO 参数会触发 MissingType。
 */
@Entity(
    tableName = "playlist_tracks",
    indices = [
        Index(value = ["playlistKey", "songKey"], unique = true),
        Index("songKey"),
    ],
)
data class PlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "playlistKey") val playlistKey: String,
    @ColumnInfo(name = "songKey") val songKey: String,
    @ColumnInfo(name = "position") val position: Int,
)
