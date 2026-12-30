package com.muse.core.player.local

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地音乐导入：把系统文件选择器（SAF）选中的音频复制进 [LocalMusicStore.importDir]。
 *
 * - 逐个文件复制：先写 `.part` 再用 rename 落盘，避免半截文件被扫描
 * - 同名且大小一致 → 视为已导入并跳过；同名不同大小 → 自动改名 `name (1).ext`
 * - 不写 MediaStore、不申请存储权限；扫描器会把导入目录一并入库
 */
@Singleton
class LocalMusicImporter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    data class ImportResult(
        val imported: Int,
        val skipped: Int,
        val failed: Int,
    ) {
        val summary: String
            get() = buildString {
                if (imported > 0) append("已导入 $imported 首")
                if (skipped > 0) append(if (isEmpty()) "" else "，").append("跳过 $skipped 首（已存在）")
                if (failed > 0) append(if (isEmpty()) "" else "，").append("失败 $failed 首")
                if (isEmpty()) append("没有选择音频文件")
            }
    }

    suspend fun import(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        val dir = LocalMusicStore.importDir(context)
        var imported = 0
        var skipped = 0
        var failed = 0

        uris.forEach { uri ->
            try {
                val meta = queryMeta(uri)
                val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                val displayName = ensureAudioExtension(sanitizeName(meta.first), mime)
                var target = File(dir, displayName)

                if (target.exists() && meta.second != null && target.length() == meta.second) {
                    skipped++
                    return@forEach
                }
                // 已由 MediaStore 索引（用户从 Music / Download 选的常见情况）→ 曲库扫得到，不再复制一份
                if (existsInMediaStore(displayName, meta.second)) {
                    skipped++
                    return@forEach
                }
                var i = 1
                while (target.exists()) {
                    target = File(dir, numberedName(displayName, i++))
                }

                val tmp = File(dir, target.name + ".part")
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tmp).use { output -> input.copyTo(output) }
                    } ?: throw IOException("无法打开文件")
                    if (tmp.length() == 0L) throw IOException("空文件")
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    imported++
                } catch (e: Exception) {
                    tmp.delete()
                    runCatching { target.delete() }
                    throw e
                }
            } catch (_: Exception) {
                failed++
            }
        }
        ImportResult(imported = imported, skipped = skipped, failed = failed)
    }

    /** 读取选择器给出的显示名与大小（拿不到时退回 Uri 末段） */
    private fun queryMeta(uri: Uri): Pair<String, Long?> {
        var name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "audio"
        var size: Long? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0) c.getString(ni)?.takeIf { it.isNotBlank() }?.let { name = it }
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        }
        return name to size
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").trim().trim('.')
        return cleaned.ifBlank { "audio" }.take(120)
    }

    /** 没有可识别音频后缀时按 MIME 补一个，保证扫描器能收录（ExoPlayer 实际靠内容嗅探） */
    private fun ensureAudioExtension(name: String, mime: String?): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in LocalMusicStore.AUDIO_EXTENSIONS) return name
        val guessed = when (mime?.lowercase()) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
            "audio/aac" -> "aac"
            "audio/ogg" -> "ogg"
            "audio/opus" -> "opus"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/x-ape", "audio/ape" -> "ape"
            "audio/x-ms-wma" -> "wma"
            else -> null
        }
        return when {
            ext.isEmpty() && guessed != null -> "$name.$guessed"
            ext.isEmpty() -> "$name.mp3"
            else -> name // 保留原后缀（未知格式也尝试入库）
        }
    }

    private fun numberedName(name: String, index: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) "${name.substring(0, dot)} ($index)${name.substring(dot)}" else "$name ($index)"
    }

    /** MediaStore 音频表里是否已有同名同大小的文件（避免导入后在曲库出现两条相同歌曲） */
    private fun existsInMediaStore(displayName: String, size: Long?): Boolean {
        if (size == null || size <= 0L) return false
        return runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID, MediaStore.MediaColumns.SIZE),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(displayName),
                null,
            )?.use { c ->
                val si = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                while (c.moveToNext()) {
                    if (si >= 0 && !c.isNull(si) && c.getLong(si) == size) return@use true
                }
                false
            } ?: false
        }.getOrDefault(false)
    }
}
