package com.muse.core.provider.node

import com.muse.core.model.Album
import com.muse.core.model.Artist
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.Health
import com.muse.core.model.LoginMethod
import com.muse.core.model.LoginMethodType
import com.muse.core.model.LyricsDocument
import com.muse.core.model.NamedId
import com.muse.core.model.Page
import com.muse.core.model.PlaybackSource
import com.muse.core.model.Playlist
import com.muse.core.model.ProviderAccount
import com.muse.core.model.QrLoginSession
import com.muse.core.model.QrPollResult
import com.muse.core.model.ProviderCapabilities
import com.muse.core.model.ProviderDescriptor
import com.muse.core.model.ProviderError
import com.muse.core.model.ProviderKind
import com.muse.core.model.QualityOption
import com.muse.core.model.QualityTier
import com.muse.core.model.Song
import com.muse.core.noderuntime.NodeBridge
import com.muse.core.provider.MusicProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 以 Node 插件为后端的通用 Provider（MUSE_PROVIDER_TECH_DESIGN.md §9）。
 *
 * 插件返回的 JSON 与 core:model 的 @Serializable 类型同形，这里直接解码；
 * 不支持的操作由插件抛 UNSUPPORTED，映射回 [ProviderError.Unsupported]。
 */
class NodeProvider(
    private val bridge: NodeBridge,
    override val descriptor: ProviderDescriptor,
    override val capabilities: ProviderCapabilities,
    val credentialFields: List<String>,
) : MusicProvider {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun initialize() {
        // 握手：确认 worker 能路由到此插件
        // 启动时 Node 运行时还在加载插件（多个 Rhine 插件可能十几秒），先等它就绪再 ping，
        // 否则会被误判为「Node 运行时未就绪」并永久停在 ERROR。
        var waited = 0L
        while (!bridge.isReady && waited < 35_000L) {
            kotlinx.coroutines.delay(200)
            waited += 200
        }
        bridge.call("ping", JsonObject(emptyMap()))
    }

    override suspend fun health(): Health {
        val t0 = System.currentTimeMillis()
        return try {
            bridge.call("ping", JsonObject(emptyMap()))
            Health(ok = true, latencyMs = System.currentTimeMillis() - t0)
        } catch (e: ProviderError) {
            Health(ok = false, latencyMs = System.currentTimeMillis() - t0, message = e.message)
        }
    }

    override suspend fun search(keyword: String, kind: EntityKind, page: Int, pageSize: Int): Page<out Any> =
        when (kind) {
            EntityKind.SONG -> searchSongs(keyword, page, pageSize)
            EntityKind.ALBUM -> searchAlbums(keyword, page, pageSize)
            EntityKind.ARTIST -> searchArtists(keyword, page, pageSize)
            EntityKind.PLAYLIST -> searchPlaylists(keyword, page, pageSize)
        }

    override suspend fun searchSongs(keyword: String, page: Int, pageSize: Int): Page<Song> =
        callPage("search", keyword, page, pageSize) { decodeList<Song>(it, "items") }

    override suspend fun searchAlbums(keyword: String, page: Int, pageSize: Int): Page<Album> =
        callPage("searchAlbums", keyword, page, pageSize) { decodeList<Album>(it, "items") }

    override suspend fun searchArtists(keyword: String, page: Int, pageSize: Int): Page<Artist> =
        callPage("searchArtists", keyword, page, pageSize) { decodeList<Artist>(it, "items") }

    override suspend fun searchPlaylists(keyword: String, page: Int, pageSize: Int): Page<Playlist> =
        callPage("searchPlaylists", keyword, page, pageSize) { decodeList<Playlist>(it, "items") }

    override suspend fun getSong(ref: EntityRef): Song? = call("getSong", refArgs(ref)) { decodeOrNull<Song>(it) }
    override suspend fun getAlbum(ref: EntityRef): Album? = call("getAlbum", refArgs(ref)) { decodeOrNull<Album>(it) }
    override suspend fun getArtist(ref: EntityRef): Artist? = call("getArtist", refArgs(ref)) { decodeOrNull<Artist>(it) }
    override suspend fun getPlaylist(ref: EntityRef): Playlist? = call("getPlaylist", refArgs(ref)) { decodeOrNull<Playlist>(it) }

    override suspend fun getAlbumSongs(albumRef: EntityRef, page: Int, pageSize: Int): Page<Song> =
        callPage("albumSongs", albumRef.id, page, pageSize, byId = true) { decodeList<Song>(it, "items") }

    override suspend fun getPlaylistSongs(playlistRef: EntityRef, page: Int, pageSize: Int): Page<Song> =
        callPage("playlistSongs", playlistRef.id, page, pageSize, byId = true) { decodeList<Song>(it, "items") }

    override suspend fun getArtistSongs(artistRef: EntityRef, page: Int, pageSize: Int): Page<Song> =
        callPage("artistSongs", artistRef.id, page, pageSize, byId = true) { decodeList<Song>(it, "items") }

    override suspend fun getArtistAlbums(artistRef: EntityRef, page: Int, pageSize: Int): Page<Album> =
        callPage("artistAlbums", artistRef.id, page, pageSize, byId = true) { decodeList<Album>(it, "items") }

    override suspend fun resolvePlayback(songRef: EntityRef, qualityId: String?): PlaybackSource? =
        call("resolvePlayback", buildJsonObject {
            put("id", songRef.id)
            if (qualityId != null) put("qualityId", qualityId)
        }) { decodeOrNull<PlaybackSource>(it) }

    override suspend fun getLyrics(songRef: EntityRef): LyricsDocument =
        call("getLyrics", refArgs(songRef)) { decodeOrNull<LyricsDocument>(it) } ?: LyricsDocument.EMPTY

    override suspend fun discover(): List<NamedId> =
        callList("discover", JsonObject(emptyMap()))

    override suspend fun discoverPage(sectionId: String, page: Int, pageSize: Int): Page<Any> =
        callPage("discoverPage", sectionId, page, pageSize, byId = true) { decodeEntities(it, "items") }

    override suspend fun categories(): List<NamedId> =
        callList("categories", JsonObject(emptyMap()))

    override suspend fun categorySongs(categoryId: String, page: Int, pageSize: Int): Page<Any> =
        callPage("categorySongs", categoryId, page, pageSize, byId = true) { decodeEntities(it, "items") }

    override suspend fun currentAccount(): ProviderAccount? =
        call("currentAccount", JsonObject(emptyMap())) { decodeOrNull<ProviderAccount>(it) }

    override suspend fun loginMethods(): List<LoginMethod> = descriptor.loginMethods

    override suspend fun beginQrLogin(): QrLoginSession =
        call("loginBegin", JsonObject(emptyMap())) { decode<QrLoginSession>(it) }

    override suspend fun pollQrLogin(key: String): QrPollResult =
        call("loginPoll", buildJsonObject { put("key", key) }) {
            // 插件两种返回形态：{pending: "waiting"|"scanned"|"expired"} 或直接 ProviderAccount
            val pending = (it["pending"] as? JsonPrimitive)?.contentOrNull
            when {
                pending == "waiting" -> QrPollResult.Waiting
                pending == "scanned" -> QrPollResult.Scanned
                pending == "expired" -> QrPollResult.Expired
                else -> decodeOrNull<ProviderAccount>(it)
                    ?.let { QrPollResult.Success(it) }
                    ?: throw ProviderError.Upstream(-1, "loginPoll: 无法识别的响应")
            }
        }

    override suspend fun sendSmsCode(phone: String): Boolean =
        call("sendSmsCode", buildJsonObject { put("phone", phone) }) { (it["ok"] as? JsonPrimitive)?.booleanOrNull ?: true }

    override suspend fun loginWithSmsCode(phone: String, code: String): ProviderAccount =
        call("loginWithSmsCode", buildJsonObject { put("phone", phone); put("code", code) }) { decode<ProviderAccount>(it) }

    override suspend fun loginWithCookie(cookie: String): ProviderAccount =
        call("loginWithCookie", buildJsonObject { put("cookie", cookie) }) { decode<ProviderAccount>(it) }

    override suspend fun logout() {
        runCatching { bridge.call("logout", JsonObject(emptyMap())) }
    }

    override suspend fun userPlaylists(): Page<Playlist> =
        call("userPlaylists", JsonObject(emptyMap())) { decodePage<Playlist>(it) }

    override suspend fun likedSongs(page: Int, pageSize: Int): Page<Song> =
        callPage("likedSongs", "", page, pageSize) { decodeList<Song>(it, "items") }

      override suspend fun likeSong(songRef: EntityRef, like: Boolean) {
          call("likeSong", buildJsonObject { put("id", songRef.id); put("like", like) }) { }
      }

      override suspend fun likedState(songRef: EntityRef): Boolean? =
          call("likedState", buildJsonObject { put("ids", JsonArray(listOf(JsonPrimitive(songRef.id)))) }) { obj ->
              when ((obj[songRef.id] as? JsonPrimitive)?.contentOrNull) {
                  "subscribed" -> true
                  "not-subscribed" -> false
                  else -> null
              }
          }

      override suspend fun addToPlaylist(playlistRef: EntityRef, songRefs: List<EntityRef>) {
          call("addToPlaylist", buildJsonObject {
              put("playlistId", playlistRef.id)
              put("songIds", JsonArray(songRefs.map { JsonPrimitive(it.id) }))
          }) { }
      }

      override suspend fun createPlaylist(name: String): Playlist =
          call("createPlaylist", buildJsonObject { put("name", name) }) { decode<Playlist>(it) }

    // ---- 分派与解码 ----

    private fun refArgs(ref: EntityRef) = buildJsonObject { put("id", ref.id) }

    private suspend fun <T> callPage(
        op: String,
        key: String,
        page: Int,
        pageSize: Int,
        byId: Boolean = false,
        decode: (JsonObject) -> List<T>,
    ): Page<T> {
        val args = buildJsonObject {
            if (key.isNotEmpty()) put(if (byId) "id" else "keyword", key)
            put("page", page)
            put("pageSize", pageSize)
        }
        return call(op, args) { obj ->
            val items = decode(obj)
            Page(
                items = items,
                rawCount = intOf(obj, "rawCount") ?: items.size,
                total = intOf(obj, "total"),
                more = boolOf(obj, "more") ?: (items.size >= pageSize),
                notice = (obj["notice"] as? JsonPrimitive)?.contentOrNull,
            )
        }
    }

    private suspend fun <T> call(op: String, args: JsonObject, block: (JsonObject) -> T): T =
        block(bridge.call(op, args) as? JsonObject ?: JsonObject(emptyMap()))

    /** 插件直接返回数组的 op（discover / categories / loginMethods） */
    private suspend inline fun <reified T> callList(op: String, args: JsonObject): List<T> {
        val element = bridge.call(op, args) as? JsonArray ?: return emptyList()
        val s = kotlinx.serialization.serializer<T>()
        return element.mapNotNull { el ->
            try {
                json.decodeFromJsonElement(s, el)
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun intOf(obj: JsonObject, key: String): Int? = (obj[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    private fun boolOf(obj: JsonObject, key: String): Boolean? = (obj[key] as? JsonPrimitive)?.booleanOrNull

    private inline fun <reified T> decode(obj: JsonObject): T =
        json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), obj)

    private inline fun <reified T> decodeOrNull(obj: JsonObject): T? {
        if (obj.isEmpty()) return null
        return runCatching { decode<T>(obj) }
            .onFailure { android.util.Log.w("NodeProvider", "decode ${T::class.simpleName} failed: ${it.message}") }
            .getOrNull()
    }

    private inline fun <reified T> decodeList(obj: JsonObject, key: String?): List<T> {
        val element = if (key == null) obj as? JsonArray else obj[key] as? JsonArray
        return element?.mapNotNull { el ->
            runCatching { json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), el) }.getOrNull()
        } ?: emptyList()
    }

    /** 按 ref.kind 多态解码：discoverPage 等混合类型的区块 */
    private fun decodeEntities(obj: JsonObject, key: String): List<Any> {
        val element = obj[key] as? JsonArray ?: return emptyList()
        return element.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val kind = ((o["ref"] as? JsonObject)?.get("kind") as? JsonPrimitive)?.contentOrNull
            runCatching {
                when (kind) {
                    "SONG" -> json.decodeFromJsonElement(kotlinx.serialization.serializer<Song>(), o)
                    "ALBUM" -> json.decodeFromJsonElement(kotlinx.serialization.serializer<Album>(), o)
                    "ARTIST" -> json.decodeFromJsonElement(kotlinx.serialization.serializer<Artist>(), o)
                    "PLAYLIST" -> json.decodeFromJsonElement(kotlinx.serialization.serializer<Playlist>(), o)
                    else -> null
                }
            }.getOrNull()
        }
    }

    private inline fun <reified T> decodePage(obj: JsonObject): Page<T> {
        val items = decodeList<T>(obj, "items")
        return Page(items, intOf(obj, "rawCount") ?: items.size, intOf(obj, "total"), boolOf(obj, "more") ?: false)
    }

    companion object {
        /** 从 PluginManifest 构造（manifest 字段对齐 Rhine：capabilities / quality.options / login.methods / credentials.auth.anyOf） */
        fun fromManifest(manifest: com.muse.core.plugin.PluginManifest, bridge: NodeBridge): NodeProvider {
            val caps = manifest.capabilities
            fun cap(name: String): Boolean = (caps?.get(name) as? JsonPrimitive)?.booleanOrNull == true
            val mutations = caps?.get("mutations") as? JsonObject
            val capabilities = ProviderCapabilities(
                search = cap("search"),
                searchSuggest = cap("suggest"),
                detail = cap("detail"),
                playback = cap("playback"),
                preview = cap("preview"),
                officialPlayback = cap("officialPlayback"),
                lyrics = cap("lyrics"),
                lyricsTranslation = cap("lyricsTranslation"),
                wordLyrics = cap("wordLyrics"),
                account = cap("account"),
                login = cap("login"),
                discover = cap("discover"),
                categories = cap("categories"),
                userPlaylists = cap("userPlaylists"),
                likedSongs = cap("likedSongs"),
                favoriteWrite = cap("favoriteWrite") || (mutations?.get("likeSong") as? JsonPrimitive)?.booleanOrNull == true,
                playlistWrite = cap("playlistWrite") || (mutations?.get("updatePlaylistTracks") as? JsonPrimitive)?.booleanOrNull == true,
                audioQuality = cap("audioQuality"),
                // 逆向插件不允许磁盘缓存音源（许可证审计 §7.2）；manifest 未显式声明时默认 false
                diskCacheAllowed = cap("diskCacheAllowed"),
            )
            val descriptor = ProviderDescriptor(
                id = manifest.id,
                displayName = manifest.display?.name ?: manifest.id,
                kind = when (manifest.kind) {
                    "open" -> ProviderKind.OPEN_LICENSED
                    "official" -> ProviderKind.OFFICIAL
                    else -> ProviderKind.REVERSE_API
                },
                version = manifest.version,
                qualityOptions = ((manifest.quality as? JsonObject)?.get("options") as? JsonArray)?.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                    QualityOption(
                        id = id,
                        label = (o["label"] as? JsonPrimitive)?.contentOrNull ?: id,
                        tier = when ((o["tier"] as? JsonPrimitive)?.contentOrNull?.lowercase()) {
                            "hq" -> QualityTier.HQ
                            "lossless", "sq" -> QualityTier.LOSSLESS
                            "hires" -> QualityTier.HIRES
                            "master" -> QualityTier.MASTER
                            else -> QualityTier.STANDARD
                        },
                    )
                } ?: emptyList(),
                // Rhine 的 login.methods 有两种写法：数组（多个方式）或单个对象（只有一种方式）
                loginMethods = run {
                    val raw = (manifest.login as? JsonObject)?.get("methods")
                    val list = when (raw) {
                        is JsonArray -> raw
                        is JsonObject -> JsonArray(listOf(raw))
                        else -> JsonArray(emptyList())
                    }
                    list.mapNotNull { el ->
                        val o = el as? JsonObject ?: return@mapNotNull null
                        val type = when ((o["type"] as? JsonPrimitive)?.contentOrNull) {
                            "qr" -> LoginMethodType.QR
                            "sms" -> LoginMethodType.SMS
                            "password" -> LoginMethodType.PASSWORD
                            else -> return@mapNotNull null
                        }
                        LoginMethod(
                            id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: type.name.lowercase(),
                            type = type,
                            label = (o["label"] as? JsonPrimitive)?.contentOrNull ?: type.name,
                        )
                    }
                },
                mediaHosts = ((manifest.media as? JsonObject)?.get("hosts") as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                order = manifest.display?.order ?: 100,
                detail = manifest.display?.detail,
                publisher = manifest.publisher,
            )
            return NodeProvider(bridge, descriptor, capabilities, extractCredentialFields(manifest.credentials))
        }

        /**
         * 提取要传给 worker 的凭据字段名。
         *
         * 来源有三处，合并去重：
         * 1. `credentials.auth.anyOf[].{cookie|token}` —— 主凭据（决定"是否已登录"的那个）
         * 2. `credentials.auth.anyOf[]` 里其他字符串值 —— 主凭据的配套字段，例如酷狗
         *    `{ token: "kugou_token", userid: "kugou_userid" }`：userDetail 要 token + userid 一起带，
         *    只传 token 上游会判 20018 失效并清凭据（真机复现：登录成功→重启→掉登录）
         * 3. `credentials.fields: ["..."]` —— 显式追加，不想塞进 anyOf 时用
         */
        fun extractCredentialFields(credentials: JsonObject?): List<String> {
            val creds = credentials ?: return emptyList()
            val auth = creds["auth"] as? JsonObject
            val anyOf = auth?.get("anyOf") as? JsonArray
            val fromAuth = anyOf?.flatMap { el ->
                val o = el as? JsonObject ?: return@flatMap emptyList()
                // cookie / token 优先；其余字符串值（userid 等）一并带上
                o.keys.mapNotNull { k -> (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
            } ?: emptyList()
            val fromFields = (creds["fields"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
                ?: emptyList()
            return (fromAuth + fromFields).distinct()
        }
    }
}
