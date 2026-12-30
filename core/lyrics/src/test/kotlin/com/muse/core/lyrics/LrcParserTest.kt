package com.muse.core.lyrics

import com.muse.core.model.LyricsTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun `普通 LRC 按时间排序并补 endMs`() {
        val lrc = """
            [00:12.50]第二句
            [00:01.00]第一句
            [00:30]第三句
        """.trimIndent()
        val r = LrcParser.parse(lrc, "test")
        val d = r.document
        assertEquals(LyricsTiming.LINE, d.timing)
        assertEquals(3, d.lines.size)
        assertEquals(1000L, d.lines[0].startMs)
        assertEquals("第一句", d.lines[0].text)
        assertEquals(12500L, d.lines[0].endMs)
        assertEquals(12500L, d.lines[1].startMs)
        assertEquals("第三句", d.lines[2].text)
        assertNull(d.lines[2].endMs)
    }

    @Test
    fun `一行多个时间标签展开为多行`() {
        val r = LrcParser.parse("[00:05.00][01:05.00][02:05.00]副歌", "t")
        assertEquals(3, r.document.lines.size)
        assertEquals(5000L, r.document.lines[0].startMs)
        assertEquals(65000L, r.document.lines[1].startMs)
        assertEquals(125000L, r.document.lines[2].startMs)
        assertTrue(r.document.lines.all { it.text == "副歌" })
    }

    @Test
    fun `分数位 1位 2位 3位都正确`() {
        assertEquals(1500L, LrcParser.toMs("0", "1", "5"))
        assertEquals(1250L, LrcParser.toMs("0", "1", "25"))
        assertEquals(1255L, LrcParser.toMs("0", "1", "255"))
        assertEquals(1255L, LrcParser.toMs("0", "1", "2559")) // 超长截断
        assertEquals(61000L, LrcParser.toMs("1", "1", null))
    }

    @Test
    fun `Enhanced LRC 逐字时间戳生成 words 且 timing 为 WORD`() {
        val lrc = "[00:10.00]<00:10.00>Prism <00:10.50>Light <00:11.20>shines"
        val d = LrcParser.parse(lrc, "t").document
        assertEquals(LyricsTiming.WORD, d.timing)
        assertEquals(1, d.lines.size)
        assertEquals("Prism Light shines", d.lines[0].text)
        val w = d.lines[0].words!!
        assertEquals(3, w.size)
        assertEquals(10000L, w[0].startMs)
        assertEquals(10500L, w[0].endMs)
        assertEquals("Prism ", w[0].text)
        assertEquals(11200L, w[2].startMs)
        assertNull(w[2].endMs)
    }

    @Test
    fun `同时间戳第二行合并为翻译`() {
        val lrc = """
            [00:10.00]Hello world
            [00:10.00]你好世界
            [00:20.00]Next line
        """.trimIndent()
        val d = LrcParser.parse(lrc, "t").document
        assertEquals(2, d.lines.size)
        assertEquals("Hello world", d.lines[0].text)
        assertEquals("你好世界", d.lines[0].translation)
        assertEquals(20000L, d.lines[0].endMs)
        assertNull(d.lines[1].translation)
    }

    @Test
    fun `元数据标签解析且 offset 并入文档`() {
        val lrc = """
            [ti:Prism Light]
            [ar:MUSE]
            [al:Test Album]
            [by:someone]
            [offset:500]
            [00:01.00]a
        """.trimIndent()
        val r = LrcParser.parse(lrc, "t")
        assertEquals("Prism Light", r.meta["ti"])
        assertEquals("MUSE", r.meta["ar"])
        assertEquals("Test Album", r.meta["al"])
        assertEquals(500L, r.document.offsetMs)
    }

    @Test
    fun `offset 超出 Rhine 限制时截断`() {
        assertEquals(10000L, LrcParser.parse("[offset:99999][00:01]a", "t").document.offsetMs)
        assertEquals(-10000L, LrcParser.parse("[offset:-99999][00:01]a", "t").document.offsetMs)
        assertEquals(0L, LrcParser.parse("[offset:abc][00:01]a", "t").document.offsetMs)
    }

    @Test
    fun `畸形输入容错`() {
        // 无时间标签的纯文本、乱标签、BOM、空行
        val lrc = "\uFEFFplain text\n[broken\n[99:99.999]x\n[]y\n\n[00:01.00]ok"
        val d = LrcParser.parse(lrc, "t").document
        // 99 秒越界 → 视为畸形忽略；[] 和 [broken 忽略
        assertEquals(1, d.lines.size)
        assertEquals("ok", d.lines[0].text)
        assertEquals(1000L, d.lines[0].startMs)
    }

    @Test
    fun `空输入返回 NONE 且 lines 为空`() {
        val d = LrcParser.parse("", "t").document
        assertEquals(LyricsTiming.NONE, d.timing)
        assertTrue(d.lines.isEmpty())
    }

    @Test
    fun `source 截断到 80 字符`() {
        val long = "x".repeat(200)
        assertEquals(80, LrcParser.parse("[00:01]a", long).document.source.length)
    }
}
