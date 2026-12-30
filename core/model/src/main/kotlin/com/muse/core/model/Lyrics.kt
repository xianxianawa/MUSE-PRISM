package com.muse.core.model

import kotlinx.serialization.Serializable

/** 歌词时间精度（借鉴 Rhine LyricsDocument.timing） */
@Serializable
enum class LyricsTiming { NONE, LINE, WORD }

/** 逐字时间戳 */
@Serializable
data class LyricWord(
    val startMs: Long,
    val endMs: Long? = null,
    val text: String,
)

@Serializable
data class LyricLine(
    val startMs: Long,
    val endMs: Long? = null,
    val text: String,
    val translation: String? = null,
    val words: List<LyricWord>? = null,
)

/**
 * 歌词文档（行级 + 逐字 + 翻译，ADR-009）。
 *
 * @property source 来源标识（本地文件名 / Provider ID），UI 显示"歌词来源"
 * @property offsetMs 手动校准偏移，正值表示歌词延后
 */
@Serializable
data class LyricsDocument(
    val source: String,
    val language: String? = null,
    val timing: LyricsTiming,
    val offsetMs: Long = 0L,
    val lines: List<LyricLine>,
    val plainText: String? = null,
) {
    companion object {
        val EMPTY = LyricsDocument(source = "", timing = LyricsTiming.NONE, lines = emptyList())
    }

    /** 当前时刻应高亮的行索引；无同步歌词时返回 -1 */
    fun currentIndexAt(positionMs: Long): Int {
        if (timing == LyricsTiming.NONE || lines.isEmpty()) return -1
        val adjusted = positionMs - offsetMs
        var idx = -1
        // 二分找最后一个 startMs <= adjusted 的行
        var lo = 0
        var hi = lines.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= adjusted) {
                idx = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return idx
    }
}
