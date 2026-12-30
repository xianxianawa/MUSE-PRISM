package com.muse.android.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 本机红心收藏的一条记录。
 * 存下展示所需的歌曲快照，这样即使不登录 / 换平台 / 塞壬唱片这类无账号平台，收藏列表也能直接显示与播放。
 */
@Serializable
data class FavoriteSong(
    val key: String,
    val providerId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long? = null,
    val addedAt: Long = 0L,
)

private val Context.favoritesDataStore by preferencesDataStore(name = "muse_favorites")

/**
 * 红心收藏仓库（本机 DataStore，JSON 字符串存列表）。
 * 所有平台通用：塞壬唱片 / 本地音乐没有平台账号体系，收藏就只存在这里；
 * 网易云 / QQ / 酷狗 / 波点 / 哔哩哔哩另外会尽力同步到平台的「我喜欢的音乐」。
 */
@Singleton
class FavoritesRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val favorites: Flow<List<FavoriteSong>> = context.favoritesDataStore.data.map { prefs ->
        prefs[KEY_ITEMS]?.let { raw ->
            runCatching { json.decodeFromString<List<FavoriteSong>>(raw) }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    /** 加入 / 移出收藏；返回操作后的收藏状态 */
    suspend fun setFavorite(song: FavoriteSong, favorite: Boolean): Boolean {
        var nowFavorite = favorite
        context.favoritesDataStore.edit { prefs ->
            val current = prefs[KEY_ITEMS]?.let { raw ->
                runCatching { json.decodeFromString<List<FavoriteSong>>(raw) }.getOrDefault(emptyList())
            } ?: emptyList()
            val next = if (favorite) {
                (listOf(song) + current.filter { it.key != song.key }).take(MAX_ITEMS)
            } else {
                current.filter { it.key != song.key }
            }
            nowFavorite = next.any { it.key == song.key }
            prefs[KEY_ITEMS] = json.encodeToString(next)
        }
        return nowFavorite
    }

    private companion object {
        val KEY_ITEMS = stringPreferencesKey("items")
        const val MAX_ITEMS = 500
    }
}
