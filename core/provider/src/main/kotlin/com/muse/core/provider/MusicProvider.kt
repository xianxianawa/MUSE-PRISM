package com.muse.core.provider

import com.muse.core.model.Album
import com.muse.core.model.Artist
import com.muse.core.model.EntityKind
import com.muse.core.model.Health
import com.muse.core.model.LyricsDocument
import com.muse.core.model.LoginMethod
import com.muse.core.model.NamedId
import com.muse.core.model.Page
import com.muse.core.model.PlaybackSource
import com.muse.core.model.Playlist
import com.muse.core.model.PlayMode
import com.muse.core.model.ProviderAccount
import com.muse.core.model.QrLoginSession
import com.muse.core.model.QrPollResult
import com.muse.core.model.ProviderCapabilities
import com.muse.core.model.ProviderDescriptor
import com.muse.core.model.ProviderError
import com.muse.core.model.QualityOption
import com.muse.core.model.Song

/**
 * 所有音源的统一契约（借鉴 Rhine port.d.ts 的 Provider 接口）。
 *
 * 实现规则：
 * 1. 未实现的能力直接抛 [ProviderError.Unsupported]，不要返回空列表假装成功
 * 2. 声明为 supported 的能力必须有实现；Registry 会在初始化时校验
 * 3. 所有 suspend 函数必须是主安全的，阻塞 IO 放 Dispatchers.IO
 * 4. 返回的 [Song.ref] / [Album.ref] 等必须使用自己的 providerId
 */
interface MusicProvider {
    val descriptor: ProviderDescriptor
    val capabilities: ProviderCapabilities

    // ---- 生命周期 ----
    /** Registry 初始化时调用一次；可以预加载账号、检查健康 */
    suspend fun initialize() {}
    suspend fun health(): Health = Health(ok = true)

    // ---- 搜索 ----
    suspend fun search(keyword: String, kind: EntityKind, page: Int, pageSize: Int): Page<out Any> =
        throw ProviderError.Unsupported("search")

    suspend fun searchSongs(keyword: String, page: Int, pageSize: Int): Page<Song> =
        search(keyword, EntityKind.SONG, page, pageSize).map { it as Song }

    suspend fun searchAlbums(keyword: String, page: Int, pageSize: Int): Page<Album> =
        search(keyword, EntityKind.ALBUM, page, pageSize).map { it as Album }

    suspend fun searchArtists(keyword: String, page: Int, pageSize: Int): Page<Artist> =
        search(keyword, EntityKind.ARTIST, page, pageSize).map { it as Artist }

    suspend fun searchPlaylists(keyword: String, page: Int, pageSize: Int): Page<Playlist> =
        search(keyword, EntityKind.PLAYLIST, page, pageSize).map { it as Playlist }

    // ---- 详情 ----
    suspend fun getSong(ref: com.muse.core.model.EntityRef): Song? = null
    suspend fun getAlbum(ref: com.muse.core.model.EntityRef): Album? = null
    suspend fun getArtist(ref: com.muse.core.model.EntityRef): Artist? = null
    suspend fun getPlaylist(ref: com.muse.core.model.EntityRef): Playlist? = null

    /** 专辑/歌单曲目列表 */
    suspend fun getAlbumSongs(albumRef: com.muse.core.model.EntityRef, page: Int, pageSize: Int): Page<Song> =
        throw ProviderError.Unsupported("getAlbumSongs")

    suspend fun getPlaylistSongs(playlistRef: com.muse.core.model.EntityRef, page: Int, pageSize: Int): Page<Song> =
        throw ProviderError.Unsupported("getPlaylistSongs")

    suspend fun getArtistSongs(artistRef: com.muse.core.model.EntityRef, page: Int, pageSize: Int): Page<Song> =
        throw ProviderError.Unsupported("getArtistSongs")

    suspend fun getArtistAlbums(artistRef: com.muse.core.model.EntityRef, page: Int, pageSize: Int): Page<Album> =
        throw ProviderError.Unsupported("getArtistAlbums")

    // ---- 播放 ----
    /**
     * 解析播放源。返回 null 表示无法播放（UI 应显示"不可用"而非报错）。
     * 需要登录的 Provider 在未登录时抛 [ProviderError.AuthExpired]。
     */
    suspend fun resolvePlayback(songRef: com.muse.core.model.EntityRef, qualityId: String?): PlaybackSource? =
        throw ProviderError.Unsupported("resolvePlayback")

    /** 歌词；没有则返回 empty */
    suspend fun getLyrics(songRef: com.muse.core.model.EntityRef): LyricsDocument = LyricsDocument.EMPTY

    // ---- 发现 ----
    suspend fun discover(): List<NamedId> = emptyList()
    /**
     * 发现分区的分页内容。区块可能混合 Song / Album / Playlist（如网易云"推荐歌单"返回
     * Playlist、"新专辑"返回 Album），所以元素类型是 [Any]，调用方按 [com.muse.core.model.EntityRef.kind]
     * 过滤自己能渲染的类型。
     */
    suspend fun discoverPage(sectionId: String, page: Int, pageSize: Int): Page<Any> =
        throw ProviderError.Unsupported("discoverPage")

    suspend fun categories(): List<NamedId> = emptyList()
    /** 同 [discoverPage]：元素按 ref.kind 多态（网易云分类返回的是歌单） */
    suspend fun categorySongs(categoryId: String, page: Int, pageSize: Int): Page<Any> =
        throw ProviderError.Unsupported("categorySongs")

    // ---- 账号 ----
    suspend fun currentAccount(): ProviderAccount? = null
    suspend fun loginMethods(): List<LoginMethod> = emptyList()

    /** 二维码登录：返回二维码（data URL）和轮询 key */
    suspend fun beginQrLogin(): QrLoginSession = throw ProviderError.Unsupported("qrLogin")

    /** 轮询扫码状态（每 2 秒一次） */
    suspend fun pollQrLogin(key: String): QrPollResult = throw ProviderError.Unsupported("qrLogin")

    suspend fun sendSmsCode(phone: String): Boolean = throw ProviderError.Unsupported("smsLogin")
    suspend fun loginWithSmsCode(phone: String, code: String): ProviderAccount =
        throw ProviderError.Unsupported("smsLogin")

    suspend fun loginWithCookie(cookie: String): ProviderAccount =
        throw ProviderError.Unsupported("cookieLogin")

    suspend fun logout() {}
    suspend fun isLoggedIn(): Boolean = currentAccount() != null

    // ---- 用户数据 ----
    suspend fun userPlaylists(): Page<Playlist> = throw ProviderError.Unsupported("userPlaylists")
    suspend fun likedSongs(page: Int, pageSize: Int): Page<Song> = throw ProviderError.Unsupported("likedSongs")
    suspend fun likeSong(songRef: com.muse.core.model.EntityRef, like: Boolean): Unit =
        throw ProviderError.Unsupported("likeSong")
    /** 平台侧是否已喜欢 / 已收藏这首歌；null = 未知（未登录 / 平台不支持查询） */
    suspend fun likedState(songRef: com.muse.core.model.EntityRef): Boolean? = null
    suspend fun addToPlaylist(playlistRef: com.muse.core.model.EntityRef, songRefs: List<com.muse.core.model.EntityRef>): Unit =
        throw ProviderError.Unsupported("addToPlaylist")
    /** 新建一个用户歌单 / 收藏夹（B 站收藏夹、网易云 / QQ / 酷狗 / 波点自建歌单）；返回新歌单 */
    suspend fun createPlaylist(name: String): Playlist = throw ProviderError.Unsupported("createPlaylist")

    // ---- 便捷 ----
    val id: String get() = descriptor.id
    val playMode: PlayMode get() = capabilities.playMode
    val qualityOptions: List<QualityOption> get() = descriptor.qualityOptions
}
