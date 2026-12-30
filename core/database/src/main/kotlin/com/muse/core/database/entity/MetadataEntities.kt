package com.muse.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "albums",
    indices = [Index("artistKey"), Index("expiresAt")],
)
data class AlbumEntity(
    @PrimaryKey val key: String,
    @ColumnInfo(name = "providerId") val providerId: String,
    @ColumnInfo(name = "remoteId") val remoteId: String,
    val title: String,
    val artist: String,
    @ColumnInfo(name = "artistKey") val artistKey: String? = null,
    @ColumnInfo(name = "coverUrl") val coverUrl: String? = null,
    @ColumnInfo(name = "releaseDate") val releaseDate: String? = null,
    @ColumnInfo(name = "trackCount") val trackCount: Int? = null,
    @ColumnInfo(name = "expiresAt") val expiresAt: Long? = null,
    @ColumnInfo(name = "updatedAt") val updatedAt: Long,
)

@Entity(
    tableName = "artists",
    indices = [Index("expiresAt")],
)
data class ArtistEntity(
    @PrimaryKey val key: String,
    @ColumnInfo(name = "providerId") val providerId: String,
    @ColumnInfo(name = "remoteId") val remoteId: String,
    val title: String,
    @ColumnInfo(name = "coverUrl") val coverUrl: String? = null,
    @ColumnInfo(name = "expiresAt") val expiresAt: Long? = null,
    @ColumnInfo(name = "updatedAt") val updatedAt: Long,
)

@Entity(
    tableName = "playlists",
    indices = [Index("providerId"), Index("expiresAt")],
)
data class PlaylistEntity(
    @PrimaryKey val key: String,
    @ColumnInfo(name = "providerId") val providerId: String,
    @ColumnInfo(name = "remoteId") val remoteId: String,
    val title: String,
    val owner: String? = null,
    @ColumnInfo(name = "coverUrl") val coverUrl: String? = null,
    @ColumnInfo(name = "trackCount") val trackCount: Int? = null,
    /** 是否为用户自建（可编辑） */
    @ColumnInfo(name = "isMine") val isMine: Boolean = false,
    @ColumnInfo(name = "expiresAt") val expiresAt: Long? = null,
    @ColumnInfo(name = "updatedAt") val updatedAt: Long,
)
