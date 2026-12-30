package com.muse.core.lyrics

import android.content.Context
import android.net.Uri
import com.muse.core.database.dao.LyricsDao
import com.muse.core.database.dao.SongDao
import com.muse.core.database.entity.LyricsCacheEntity
import com.muse.core.model.EntityKind
import com.muse.core.model.EntityRef
import com.muse.core.model.LyricsDocument
import com.muse.core.model.ProviderError
import com.muse.core.provider.ProviderRegistry
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** UI 看到的歌词状态 */
data class LyricsUiState(
    val document: LyricsDocument = LyricsDocument.EMPTY,
    val loading: Boolean = false,
    /** 来源说明，如 "本地文件 xxx.lrc" / "来自 local" */
    val sourceLabel: String? = null,
    /** 已确认无歌词（负缓存），区别于"还没加载" */
    val noLyrics: Boolean = false,
    val error: String? = null,
)

/**
 * 歌词聚合层（规范 §九 LyricsRepository）。
 *
 * 来源优先级（每首歌只取一个来源，不跨平台混合——规范 §九）：
 * 1. Room 缓存命中 → 直接解析（含用户校准 offset）
 * 2. 对应 Provider 的 getLyrics()（Registry.call 包装，Provider 失败不中断）
 * 3. 都没有 → 写入负缓存（rawLrc=null），下次不重复请求
 *
 * 本地 .lrc 导入走 SAF（ACTION_OPEN_DOCUMENT），由 UI 层选文件后调 [importFromFile]。
 * 不自动扫描文件系统找同名 .lrc：scoped storage 下其他 app 创建的非媒体文件读不到，
 * 自动匹配会给用户错误预期。
 */
@Singleton
class LyricsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lyricsDao: LyricsDao,
    private val songDao: SongDao,
    private val registry: ProviderRegistry,
) {
    /** 观察某首歌的歌词（Room 驱动，校准后自动刷新） */
    fun observe(songKey: String): Flow<LyricsUiState> = lyricsDao.observe(songKey).map { entry ->
        if (entry == null) {
            LyricsUiState()
        } else {
            entry.toUiState()
        }
    }

    /**
     * 加载歌词：缓存命中直接返回；否则查 Provider 并写缓存。
     * 幂等，可重复调用。
     */
    suspend fun load(songKey: String): LyricsUiState = withContext(Dispatchers.IO) {
        lyricsDao.get(songKey)?.let { return@withContext it.toUiState() }

        val song = songDao.getByKey(songKey) ?: return@withContext LyricsUiState(error = "歌曲不存在")
        val provider = registry.get(song.providerId)
        val now = System.currentTimeMillis()

        val raw = try {
            if (provider != null && provider.capabilities.lyrics) {
                val doc = registry.call(song.providerId) {
                    getLyrics(EntityRef(providerId = song.providerId, kind = EntityKind.SONG, id = song.remoteId))
                }
                doc.takeIf { it.lines.isNotEmpty() }?.let { serialize(it) }
            } else null
        } catch (e: ProviderError) {
            if (e is ProviderError.AuthExpired) return@withContext LyricsUiState(error = "需要登录后才能获取歌词")
            null
        }

        val entry = LyricsCacheEntity(
            songKey = songKey,
            providerId = song.providerId,
            source = if (raw != null) song.providerId else "none",
            rawLrc = raw,
            timing = if (raw != null) "line" else "none",
            updatedAt = now,
        )
        lyricsDao.upsert(entry)
        entry.toUiState()
    }

    /**
     * 用户通过 SAF 选了 .lrc 文件，导入并绑定到歌曲。
     * @return 解析结果（失败时 error 有值，不写缓存）
     */
    suspend fun importFromFile(songKey: String, uri: Uri): LyricsUiState = withContext(Dispatchers.IO) {
        val song = songDao.getByKey(songKey) ?: return@withContext LyricsUiState(error = "歌曲不存在")
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { s ->
                s.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull() ?: return@withContext LyricsUiState(error = "无法读取文件")

        val parsed = LrcParser.parse(text, sourceLabel(uri))
        if (parsed.document.lines.isEmpty()) {
            return@withContext LyricsUiState(error = "文件里没有时间轴歌词", sourceLabel = sourceLabel(uri))
        }
        val entry = LyricsCacheEntity(
            songKey = songKey,
            providerId = song.providerId,
            source = sourceLabel(uri),
            rawLrc = text,
            timing = parsed.document.timing.name.lowercase(),
            updatedAt = System.currentTimeMillis(),
        )
        lyricsDao.upsert(entry)
        entry.toUiState()
    }

    /** 手动校准：调整偏移并持久化 */
    suspend fun adjustOffset(songKey: String, deltaMs: Long) = withContext(Dispatchers.IO) {
        val current = lyricsDao.get(songKey) ?: return@withContext
        val newOffset = (current.offsetMs + deltaMs).coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        lyricsDao.updateOffset(songKey, newOffset, System.currentTimeMillis())
    }

    suspend fun resetOffset(songKey: String) = withContext(Dispatchers.IO) {
        lyricsDao.updateOffset(songKey, 0L, System.currentTimeMillis())
    }

    /** 从 Room 行解析成 UI 状态（每次重新解析，LRC 文本一般 <100KB，可接受） */
    private fun LyricsCacheEntity.toUiState(): LyricsUiState {
        val raw = rawLrc
            ?: return LyricsUiState(noLyrics = true, sourceLabel = "已确认无歌词")
        val doc = LrcParser.parse(raw, source).document
            // 文件内 [offset:] + 用户手动校准 = 最终偏移
            .let { parsed ->
                if (offsetMs == 0L) parsed else parsed.copy(offsetMs = parsed.offsetMs + offsetMs)
            }
        return LyricsUiState(
            document = doc,
            sourceLabel = sourceLabelFor(source),
            noLyrics = doc.lines.isEmpty(),
        )
    }

    private fun sourceLabel(uri: Uri): String {
        val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
        return name ?: uri.lastPathSegment ?: "本地文件"
    }

    /** Provider 返回的 LyricsDocument 序列化回 LRC 文本存库（保留行级时间轴 + 翻译） */
    private fun serialize(doc: LyricsDocument): String = buildString {
        doc.lines.forEach { line ->
            append('[').append(formatTime(line.startMs)).append(']').append(line.text).append('\n')
            line.translation?.let { append('[').append(formatTime(line.startMs)).append(']').append(it).append('\n') }
        }
    }

    private fun formatTime(ms: Long): String {
        val total = ms / 10
        val m = total / 6000
        val s = (total % 6000) / 100
        val cs = total % 100
        return "%02d:%02d.%02d".format(m, s, cs)
    }

    companion object {
        private const val MAX_OFFSET_MS = 10_000L

        fun sourceLabelFor(source: String): String = when (source) {
            "local" -> "本地音乐"
            "none" -> "无"
            else -> if (source.endsWith(".lrc", ignoreCase = true)) "本地文件 · $source" else "来源 · $source"
        }
    }
}
