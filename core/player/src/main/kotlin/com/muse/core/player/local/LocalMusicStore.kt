package com.muse.core.player.local

import android.content.Context
import java.io.File

/**
 * 本地音乐「导入目录」约定：SAF 选中的音频复制到 app 自有外部存储
 * `Android/data/<pkg>/files/Music/muse_imported/`。
 *
 * 选这个位置的原因：
 * - 不需要任何存储权限（scoped storage 下 app 可自由读写自己的 external files 目录）
 * - 不经 MediaStore，卸载 app 时系统一并清理，不污染用户公共 Music 目录
 * - 与 MediaStore 歌曲分开：扫描时两路合并，key 前缀 `local:imported:` 不冲突
 */
object LocalMusicStore {
    private const val DIR_NAME = "muse_imported"

    /** 支持的音频后缀（选择器给的是 audio/*，个别文件管理器 `*/*` 放行时做兜底过滤） */
    val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "wma", "dsf", "dff", "alac", "mka",
    )

    fun importDir(context: Context): File {
        val base = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC)
            ?: File(context.filesDir, "music")
        return File(base, DIR_NAME).apply { if (!exists()) mkdirs() }
    }

    fun listAudioFiles(context: Context): List<File> {
        val dir = importDir(context)
        val files = dir.listFiles() ?: return emptyList()
        return files.filter { file ->
            file.isFile && !file.name.endsWith(".part") && file.extension.lowercase() in AUDIO_EXTENSIONS
        }
    }

    /** 导入文件 key：文件名稳定；同名文件导入时自动改名，不覆盖已有文件 */
    fun importedKey(fileName: String): String = "local:imported:$fileName"
}
