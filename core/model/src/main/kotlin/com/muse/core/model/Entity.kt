package com.muse.core.model

import kotlinx.serialization.Serializable

/** 实体种类 */
@Serializable
enum class EntityKind { SONG, ALBUM, ARTIST, PLAYLIST }

/** 所有实体共用的来源引用：哪个 Provider 的哪种实体的哪个 ID */
@Serializable
data class EntityRef(
    val providerId: String,
    val kind: EntityKind,
    val id: String,
)

/** 统一的稳定键：provider:kind:id，用于 Compose key 和数据库主键 */
val EntityRef.key: String get() = "$providerId:${kind.name.lowercase()}:$id"

@Serializable
data class ArtistRef(
    val id: String,
    val name: String,
)

/**
 * 歌曲（统一模型，借鉴 Rhine Track 的思想）。
 * 平台特有字段放 [extensions]，key 必须带 provider 前缀，core 不解释。
 */
@Serializable
data class Song(
    val ref: EntityRef,
    val title: String,
    val translatedTitle: String? = null,
    val artist: String,
    val artists: List<ArtistRef> = emptyList(),
    val albumId: String? = null,
    val album: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long? = null,
    val releaseDate: String? = null,
    val wiki: String? = null,
    val isPreview: Boolean = false,
    val extensions: Map<String, String> = emptyMap(),
) {
    init {
        require(ref.kind == EntityKind.SONG) { "Song.ref.kind must be SONG" }
    }
}

@Serializable
data class Album(
    val ref: EntityRef,
    val title: String,
    val artist: String,
    val artists: List<ArtistRef> = emptyList(),
    val coverUrl: String? = null,
    val releaseDate: String? = null,
    val trackCount: Int? = null,
    /** 简介（合集详情页展示）；目录条目通常没有 */
    val description: String? = null,
    val extensions: Map<String, String> = emptyMap(),
) {
    init {
        require(ref.kind == EntityKind.ALBUM) { "Album.ref.kind must be ALBUM" }
    }
}

@Serializable
data class Artist(
    val ref: EntityRef,
    val title: String,
    val coverUrl: String? = null,
    val extensions: Map<String, String> = emptyMap(),
) {
    init {
        require(ref.kind == EntityKind.ARTIST) { "Artist.ref.kind must be ARTIST" }
    }
}

@Serializable
data class Playlist(
    val ref: EntityRef,
    val title: String,
    val owner: String? = null,
    val coverUrl: String? = null,
    val trackCount: Int? = null,
    /** 简介（合集详情页展示）；目录条目通常没有 */
    val description: String? = null,
    val extensions: Map<String, String> = emptyMap(),
) {
    init {
        require(ref.kind == EntityKind.PLAYLIST) { "Playlist.ref.kind must be PLAYLIST" }
    }
}
