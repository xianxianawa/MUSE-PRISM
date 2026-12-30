package com.muse.core.player.local

import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import com.muse.core.database.dao.SongDao
import com.muse.core.database.entity.SongEntity
import com.muse.core.model.QualityTier
import com.muse.core.player.QueueManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地音乐扫描器：MediaStore → Room songs 表（isLocal=1）。
 *
 * - key = "local:song:<MediaStore _ID>"（文件未删除时稳定）
 * - 增量：只对新增/修改的文件重新读元数据，其余复用 Room 记录
 * - 音质从文件名推断（Rhine localFilenameTiers），不分析音频
 * - 播放走 content:// Uri（scoped storage 下 file:// 会 EACCES）
 *
 * 需要 READ_MEDIA_AUDIO 权限，否则 query 返回空或抛 SecurityException。
 */
@Singleton
class LocalLibraryScanner @Inject constructor(
    @ApplicationContext private val context: android.content.Context,
    private val songDao: SongDao,
    private val queueManager: QueueManager,
) {
    data class ScanResult(val added: Int, val updated: Int, val removed: Int, val total: Int)

    suspend fun scan(): ScanResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val known = songDao.getLocalModifiedMap().associate { it.key to it.localModified }

        val items = mutableListOf<SongEntity>()
        var added = 0
        var updated = 0
        // MediaStore 已收录的 文件名+大小：导入目录里同样的文件不再重复入库
        val mediaStoreByNameSize = HashSet<Pair<String, Long>>()

        context.contentResolver.query(COLLECTION, PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
                val path = c.getString(c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)) ?: continue
                val modified = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)) * 1000
                val size = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE))
                if (size > 0) mediaStoreByNameSize += path.substringAfterLast('/') to size
                val key = keyOf(id)
                val prevModified = known[key]

                val item = if (prevModified != null && prevModified == modified) {
                    // 未变化：复用 Room 记录，不重读元数据
                    songDao.getByKey(key) ?: readEntity(c, id, path, modified)
                } else {
                    if (prevModified == null) added++ else updated++
                    readEntity(c, id, path, modified)
                }
                items += item.copy(updatedAt = now)
            }
        }

        // 导入目录：SAF 导入到 app 自有 Music 目录的文件（不经 MediaStore），与上面合并入库
        LocalMusicStore.listAudioFiles(context).forEach { file ->
            // 系统随后把原文件也索引进 MediaStore（同名同大小）→ 跳过导入副本，避免曲库出现两条
            if (mediaStoreByNameSize.contains(file.name to file.length())) return@forEach
            val key = LocalMusicStore.importedKey(file.name)
            val modified = file.lastModified()
            val prevModified = known[key]
            val item = if (prevModified != null && prevModified == modified) {
                songDao.getByKey(key) ?: readImportedEntity(file, modified)
            } else {
                if (prevModified == null) added++ else updated++
                readImportedEntity(file, modified)
            }
            items += item.copy(updatedAt = now)
        }

        songDao.syncLocal(items, now)
        val newKeys = items.mapTo(HashSet()) { it.key }
        val removed = known.keys.count { it !in newKeys }
        ScanResult(added, updated, removed, items.size)
    }

    private fun readEntity(c: android.database.Cursor, id: Long, path: String, modified: Long): SongEntity {
        fun str(col: String) = c.getString(c.getColumnIndexOrThrow(col)).cleanOrNull()
        val fileName = path.substringAfterLast('/')
        val artist = str(MediaStore.Audio.Media.ARTIST) ?: "未知歌手"
        val albumId = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID))
        return SongEntity(
            key = keyOf(id),
            providerId = PROVIDER_ID,
            remoteId = id.toString(),
            title = str(MediaStore.Audio.Media.TITLE) ?: fileName.substringBeforeLast('.'),
            artist = artist,
            artistKey = "local:artist:${artist.lowercase()}",
            albumKey = "local:album:$albumId",
            album = str(MediaStore.Audio.Media.ALBUM) ?: "未知专辑",
            coverUrl = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, albumId).toString(),
            durationMs = c.getLong(c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)).takeIf { it > 0 },
            localPath = path,
            contentUri = ContentUris.withAppendedId(COLLECTION, id).toString(),
            isLocal = true,
            localModified = modified,
            updatedAt = System.currentTimeMillis(),
        )
    }

    /** 导入文件 → SongEntity：读内嵌标签（标题 / 歌手 / 专辑 / 时长 / 封面），读不到时按文件名兜底 */
    private fun readImportedEntity(file: File, modified: Long): SongEntity {
        val retriever = MediaMetadataRetriever()
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var duration: Long? = null
        var coverUrl: String? = null
        try {
            retriever.setDataSource(file.absolutePath)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.cleanOrNull()
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.cleanOrNull()
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.cleanOrNull()
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0 }
            val picture = retriever.embeddedPicture
            if (picture != null && picture.isNotEmpty()) {
                coverUrl = saveImportedCover(file.name, picture)
            }
        } catch (_: Exception) {
            // 标签读不到就按文件名兜底，不阻塞入库
        } finally {
            runCatching { retriever.release() }
        }
        val fallbackTitle = file.name.substringBeforeLast('.').ifBlank { file.name }
        val resolvedTitle = title ?: fallbackTitle
        val resolvedArtist = artist ?: "未知歌手"
        val resolvedAlbum = album ?: "未知专辑"
        return SongEntity(
            key = LocalMusicStore.importedKey(file.name),
            providerId = PROVIDER_ID,
            remoteId = file.name,
            title = resolvedTitle,
            artist = resolvedArtist,
            artistKey = "local:artist:${resolvedArtist.lowercase()}",
            albumKey = "local:album:imported:${resolvedAlbum.lowercase()}",
            album = resolvedAlbum,
            coverUrl = coverUrl,
            durationMs = duration,
            localPath = file.absolutePath,
            contentUri = Uri.fromFile(file).toString(),
            isLocal = true,
            localModified = modified,
            updatedAt = System.currentTimeMillis(),
        )
    }

    /** 内嵌封面写到 cacheDir（随导入文件名稳定），供 Coil 加载 */
    private fun saveImportedCover(fileName: String, bytes: ByteArray): String? = runCatching {
        val dir = File(context.cacheDir, "imported_covers").apply { if (!exists()) mkdirs() }
        val cover = File(dir, "${fileName.hashCode().toUInt().toString(16)}.img")
        if (!cover.exists() || cover.length() != bytes.size.toLong()) cover.writeBytes(bytes)
        Uri.fromFile(cover).toString()
    }.getOrNull()

    /** Room 歌曲转 Media3 MediaItem */
    fun toMediaItem(song: SongEntity): MediaItem = queueManager.toMediaItem(
        key = song.key,
        title = song.title,
        artist = song.artist,
        album = song.album,
        coverUrl = song.coverUrl,
        durationMs = song.durationMs,
        localPath = null,
        contentUri = song.contentUri,
    )

    companion object {
        const val PROVIDER_ID = "local"
        fun keyOf(mediaStoreId: Long) = "local:song:$mediaStoreId"

        private val COLLECTION = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        private val PROJECTION = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.SIZE,
        )

        /**
         * 从文件名推断音质（Rhine localFilenameTiers），只做字符串匹配。
         * 优先级：master > hires > lossless > hq > 按扩展名 > standard
         */
        fun inferTier(fileName: String): QualityTier {
            val n = fileName.lowercase()
            return when {
                MASTER_MARKERS.any(n::contains) -> QualityTier.MASTER
                HIRES_MARKERS.any(n::contains) -> QualityTier.HIRES
                LOSSLESS_MARKERS.any(n::contains) -> QualityTier.LOSSLESS
                HQ_MARKERS.any(n::contains) -> QualityTier.HQ
                n.endsWith(".flac") || n.endsWith(".ape") || n.endsWith(".wav") || n.endsWith(".dsf") -> QualityTier.LOSSLESS
                else -> QualityTier.STANDARD
            }
        }

        private val MASTER_MARKERS = listOf("[master]", "jymaster", "母带", "master quality")
        private val HIRES_MARKERS = listOf("[atmos]", "[sky]", "全景声", "沉浸", "dolby atmos", "hires", "hi-res", "hi_res")
        private val LOSSLESS_MARKERS = listOf("[lossless]", "无损", "sq)")
        private val HQ_MARKERS = listOf("jyeffect", "臻音", "320k", "[hq]")
    }

    private fun String?.cleanOrNull(): String? =
        if (this == null || isBlank() || this == "<unknown>") null else this
}
