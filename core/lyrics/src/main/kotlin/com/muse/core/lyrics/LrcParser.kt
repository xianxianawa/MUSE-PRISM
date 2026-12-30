package com.muse.core.lyrics

import com.muse.core.model.LyricLine
import com.muse.core.model.LyricWord
import com.muse.core.model.LyricsDocument
import com.muse.core.model.LyricsTiming

/**
 * LRC 歌词解析器（规范 §九 LyricsParser）。
 *
 * 支持：
 * - 普通 LRC：`[mm:ss.xx]文本`，一行多个时间标签 → 展开为多行
 * - Enhanced LRC：行内 `<mm:ss.xx>` 逐字时间戳（含 `<mm:ss.xx>` 单词重叠写法）
 * - 元数据标签：`[ti:]` `[ar:]` `[al:]` `[by:]` `[offset:]`，其中 offset 并入文档
 * - 翻译合并：同时间戳的第二行并入上一行的 translation（Rhine LyricsDocument 的 translation 字段）
 * - 畸形容错：无法解析的标签忽略；排序不稳定时按 startMs 稳定排序
 */
object LrcParser {

    /** 一行允许的最大时间标签数，防止畸形输入爆炸 */
    private const val MAX_TAGS_PER_LINE = 32
    /** Rhine 契约限制 offsetMs 在 ±10000 */
    private const val MAX_OFFSET_MS = 10_000L

    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TAG = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val META_TAG_AT_START = Regex("""\[([a-zA-Z]+):([^]]*)]""")

    data class ParseResult(
        val document: LyricsDocument,
        /** 文件里声明的元数据（ti/ar/al/by），供 UI 显示或匹配用 */
        val meta: Map<String, String>,
    )

    /**
     * 解析 LRC 文本。
     * @param source 来源标识，写进 document.source（Rhine 要求 1-80 字符）
     */
    fun parse(text: String, source: String): ParseResult {
        val meta = LinkedHashMap<String, String>()
        val entries = ArrayList<Entry>(64)
        var fileOffsetMs = 0L
        var hasWordTiming = false

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().trimStart('\uFEFF')
            if (line.isEmpty()) return@forEach

            // 行首一个或多个元数据标签（如 "[offset:500][00:01]a" 或纯 "[ti:xxx]" 行）
            var rest = line
            while (true) {
                val m = META_TAG_AT_START.matchAt(rest, 0) ?: break
                val key = m.groupValues[1].lowercase()
                val value = m.groupValues[2].trim()
                when (key) {
                    "offset" -> fileOffsetMs = value.toLongOrNull()?.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS) ?: 0L
                    "ti", "ar", "al", "by", "re", "ve" -> if (value.isNotEmpty()) meta[key] = value
                }
                rest = rest.substring(m.range.last + 1)
            }
            if (rest.isEmpty()) return@forEach

            // 收集本行所有时间标签 + 标签后的文本
            val times = ArrayList<Long>(4)
            var textStart = rest.length
            var cursor = 0
            var tagCount = 0
            while (cursor < rest.length && tagCount < MAX_TAGS_PER_LINE) {
                val m = TIME_TAG.matchAt(rest, cursor) ?: break
                val ms = toMsOrNull(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                if (ms == null) break // 秒/分越界视为畸形，停止解析本行
                times += ms
                cursor = m.range.last + 1
                textStart = cursor
                tagCount++
            }
            if (times.isEmpty()) return@forEach // 纯文本行（或畸形标签）忽略

            val body = rest.substring(textStart).trim()
            val (plain, words) = splitEnhanced(body)
            if (words != null) hasWordTiming = true
            for (t in times) {
                entries += Entry(startMs = t, text = plain, words = words)
            }
        }

        // 同一时间戳的多行：第一行原文，第二行翻译（常见于双语 LRC）
        entries.sortWith(compareBy({ it.startMs }, { it.order }))
        val lines = ArrayList<LyricLine>(entries.size)
        for (e in entries) {
            val last = lines.lastOrNull()
            if (last != null && last.startMs == e.startMs && last.translation == null && last.text != e.text) {
                lines[lines.lastIndex] = last.copy(translation = e.text)
            } else {
                // 行结束时间 = 下一行开始时间（翻译行不参与）
                lines += LyricLine(startMs = e.startMs, text = e.text, words = e.words)
            }
        }
        // 补 endMs：下一行 startMs；最后一行不设
        for (i in 0 until lines.lastIndex) {
            lines[i] = lines[i].copy(endMs = lines[i + 1].startMs)
        }

        val timing = when {
            hasWordTiming -> LyricsTiming.WORD
            lines.isNotEmpty() -> LyricsTiming.LINE
            else -> LyricsTiming.NONE
        }
        return ParseResult(
            document = LyricsDocument(
                source = source.take(80),
                timing = timing,
                offsetMs = fileOffsetMs,
                lines = lines,
            ),
            meta = meta,
        )
    }

    private data class Entry(val startMs: Long, val text: String, val words: List<LyricWord>?, val order: Int = 0)

    /**
     * 拆分 Enhanced LRC 行内逐字标签。
     * `<mm:ss.xx>字<mm:ss.xx>字` → words=[...]; 无标签时 words=null。
     * 单词 endMs = 下一个 word 的 startMs（最后一个不设）。
     */
    internal fun splitEnhanced(body: String): Pair<String, List<LyricWord>?> {
        if (!body.contains('<')) return body to null
        val words = ArrayList<LyricWord>()
        val plain = StringBuilder()
        var cursor = 0
        var lastStart: Long? = null
        while (cursor < body.length) {
            val m = WORD_TAG.matchAt(body, cursor)
            if (m == null) {
                // 到下一个 '<' 之前的文本属于上一个 word
                val next = body.indexOf('<', cursor).let { if (it < 0) body.length else it }
                val chunk = body.substring(cursor, next)
                if (lastStart != null && chunk.isNotEmpty()) {
                    words += LyricWord(startMs = lastStart, text = chunk)
                    plain.append(chunk)
                }
                cursor = next
                continue
            }
            lastStart = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            cursor = m.range.last + 1
        }
        if (words.isEmpty()) return body to null
        // 补 endMs
        for (i in 0 until words.lastIndex) {
            words[i] = words[i].copy(endMs = words[i + 1].startMs)
        }
        return plain.toString() to words
    }

    /** LRC 的分数位：2 位 = 厘秒，3 位 = 毫秒；1 位按十分之一秒处理 */
    internal fun toMsOrNull(min: String, sec: String, frac: String?): Long? {
        val s = sec.toIntOrNull() ?: return null
        if (s > 59) return null
        val m = min.toLong()
        val f = when (frac?.length) {
            null, 0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return m * 60_000 + s * 1000 + f
    }

    internal fun toMs(min: String, sec: String, frac: String?): Long = toMsOrNull(min, sec, frac) ?: 0L
}
