package io.legado.app.ui.book.read.page.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 排版纯算术的单元测试。
 *
 * 这些函数原先都是 TextChapterLayout 的私有方法，只能靠整章排版才能间接验证，
 * 而最近的 bug（命中字距在复用宽度缓存上越界、命中行行距未计入翻页）恰恰都
 * 发生在这里。抽成顶层函数后可以脱离 Android 环境直接断言。
 *
 * 命名里的「复用缓冲」指 TextChapterLayout.floatArray：它只增不减，长度可能
 * 大于当前段落的文字长度，尾部留着上一段的脏数据。这是本文件多处契约的由来。
 */
class LayoutMathTest {

    // ---------------- mergeWidthAdd ----------------

    @Test
    fun `宽度合并为空时原样返回另一份数组`() {
        val a = floatArrayOf(1f, 2f)
        assertSame(a, mergeWidthAdd(a, null))
        assertSame(a, mergeWidthAdd(null, a))
        assertNull(mergeWidthAdd(null, null))
    }

    @Test
    fun `宽度合并逐位相加`() {
        val merged = mergeWidthAdd(floatArrayOf(1f, 2f, 0f), floatArrayOf(0.5f, 0f, 3f))
        assertEquals(1.5f, merged?.get(0))
        assertEquals(2f, merged?.get(1))
        assertEquals(3f, merged?.get(2))
    }

    @Test
    fun `宽度合并要求两份数组等长`() {
        // 旧实现取 a.size 作输出长度，b 更长时静默丢掉尾部。
        // 两侧宽度都按段落字符数构造，不等长说明调用方算错了位置，应当立刻暴露。
        val failure = runCatching {
            mergeWidthAdd(floatArrayOf(1f, 2f), floatArrayOf(1f, 2f, 3f))
        }.exceptionOrNull()
        assertTrue("长度不等应当抛异常", failure is IllegalArgumentException)
    }

    // ---------------- extractLineSpacing ----------------

    private fun spacingStyle(top: Float, bottom: Float) = CharStyle(
        lineSpacingEnabled = true,
        lineSpacingTop = top,
        lineSpacingBottom = bottom,
    )

    @Test
    fun `命中行行距取区间内上下留白各自的最大值`() {
        val styles = arrayOf<CharStyle?>(
            null,
            spacingStyle(4f, 1f),
            spacingStyle(2f, 9f),
            null,
        )
        val (top, bottom) = extractLineSpacing(styles, 0, 4)
        assertEquals(4f, top)
        assertEquals(9f, bottom)
    }

    @Test
    fun `区间为半开区间且越界时向内收敛`() {
        val styles = arrayOf<CharStyle?>(null, spacingStyle(5f, 6f))
        // end 落在数组长度之外：只统计到最后一个可用样式
        assertEquals(5f, extractLineSpacing(styles, 0, 99).first)
        // start 为负：从 0 开始统计
        assertEquals(5f, extractLineSpacing(styles, -3, 2).first)
        // 空区间
        assertEquals(0f, extractLineSpacing(styles, 2, 2).first)
        assertEquals(0f, extractLineSpacing(styles, 3, 1).first)
    }

    @Test
    fun `没有启用行距的样式时返回零`() {
        val styles = arrayOf<CharStyle?>(CharStyle(lineSpacingTop = 9f), null)
        assertEquals(0f, extractLineSpacing(styles, 0, 2).first)
        assertEquals(0f, extractLineSpacing(null, 0, 2).first)
    }

    // ---------------- paragraphIndentLength ----------------

    @Test
    fun `段落缩进长度按首部是否匹配缩进串决定`() {
        assertEquals(2, paragraphIndentLength("　　abc", "　　", isTitle = false))
        assertEquals(0, paragraphIndentLength("abc", "　　", isTitle = false))
    }

    @Test
    fun `标题与空缩进不计缩进且短文本不匹配`() {
        assertEquals(0, paragraphIndentLength("　　abc", "　　", isTitle = true))
        assertEquals(0, paragraphIndentLength("　　abc", "", isTitle = false))
        // 文本长度不足缩进串长度时直接返回 0，避免 startsWith 的空匹配歧义
        assertEquals(0, paragraphIndentLength("　", "　　", isTitle = false))
        assertEquals(0, paragraphIndentLength("", "　　", isTitle = false))
    }

    // ---------------- needNewPage ----------------

    @Test
    fun `请求高度超出可视高度或为哨兵值时换页`() {
        assertTrue(needNewPage(101f, 100))
        assertTrue(needNewPage(-1f, 100))
    }

    @Test
    fun `恰好等于可视高度不换页`() {
        assertTrue(!needNewPage(100f, 100))
        assertTrue(!needNewPage(0f, 100))
    }

    // ---------------- isZeroWidthChar ----------------

    @Test
    fun `零宽字符识别`() {
        assertTrue(isZeroWidthChar('\u200b')) // 零宽空格
        assertTrue(isZeroWidthChar('\u200c')) // 零宽非连接符
        assertTrue(isZeroWidthChar('\u200d')) // 零宽连接符
        assertTrue(isZeroWidthChar('\u2060')) // word joiner
        assertTrue(!isZeroWidthChar('a'))
        assertTrue(!isZeroWidthChar(' '))
        assertTrue(!isZeroWidthChar('　')) // 全角空格有宽度
    }

    // ---------------- measureTextSplit ----------------

    @Test
    fun `字符簇切分把宽度为零的组合记号并入前一簇`() {
        // 变体选择符 / 组合记号宽度为 0 且不是零宽字符，归入前一簇，
        // 这样测量时基字符和它一起算，不会把基字符宽度单独算错
        val (clusters, widths) = measureTextSplit(
            text = "a\u0301b",
            widths = floatArrayOf(10f, 0f, 20f),
        )
        assertEquals(listOf("a\u0301", "b"), clusters)
        assertEquals(listOf(10f, 20f), widths)
    }

    @Test
    fun `字符簇切分对精确长度的宽度数组按下标读取`() {
        // 关键契约：widths 必须与 text 等长，函数内不再有任何隐式偏移。
        // 旧实现把整段 widthsArray 和行内偏移一起传入，start 被吃掉、
        // 只是靠复用缓冲更长才没越界。
        val (clusters, widths) = measureTextSplit("abc", floatArrayOf(7f, 0f, 8f))
        assertEquals(listOf("ab", "c"), clusters)
        assertEquals(listOf(7f, 8f), widths)
    }

    @Test
    fun `字符簇切分在宽度数组过短时抛异常而不是静默读零`() {
        val failure = runCatching {
            measureTextSplit("abcd", floatArrayOf(1f, 2f))
        }.exceptionOrNull()
        assertTrue("宽度数组长度不足应当抛异常", failure is IllegalArgumentException)
    }

    @Test
    fun `零宽字符自己起一簇而不是并入前一簇`() {
        // 零宽空格占一个真实字符位置，ZhLayout 需要知道它存在，所以不能被前一簇吃掉。
        // 注意此时它会带一个宽度为 0 的簇——这是有意的：调用方按簇数取宽度，簇数多于
        // 有宽度的簇数不会丢字，只会多出一个零宽条目。
        val (clusters, widths) = measureTextSplit("a\u200bb", floatArrayOf(10f, 0f, 20f))
        assertEquals(listOf("a", "\u200b", "b"), clusters)
        assertEquals(listOf(10f, 0f, 20f), widths)
    }

    @Test
    fun `字符簇切分保证簇数与宽度数一致`() {
        // 两者是配对返回的，数量不一致会让调用方按下标读取时错位
        listOf("abc", "a\u200bb", "a\u0301b", "\u200b\u200b").forEach { text ->
            val widths = FloatArray(text.length) { if (it % 2 == 0) 5f else 0f }
            val (clusters, clusterWidths) = measureTextSplit(text, widths)
            assertEquals("文本[$text]的簇数与宽度数不一致", clusters.size, clusterWidths.size)
        }
    }

    // ---------------- sliceForSegment ----------------

    @Test
    fun `复用缓冲切片给出与段落等长的精确视图`() {
        // 模拟复用缓冲：容量 8，当前只用前 3 位，尾部是上一段的脏数据
        val buffer = floatArrayOf(1f, 2f, 3f, 99f, 99f, 99f, 99f, 99f)
        val slice = buffer.sliceForSegment(length = 3)
        assertEquals(3, slice.size)
        assertEquals(listOf(1f, 2f, 3f), slice.toList())
    }

    @Test
    fun `复用缓冲切片按请求长度截取且不受尾部脏数据影响`() {
        // FloatArray 没有零拷贝切片，sliceForSegment 必然复制。这里要钉住的是它
        // 只取前 length 个元素，尾部残留不会渗进结果。
        val buffer = floatArrayOf(1f, 2f, 99f, 99f)
        val slice = buffer.sliceForSegment(length = 2)
        assertEquals(2, slice.size)
        assertEquals(listOf(1f, 2f), slice.toList())
    }

    @Test
    fun `复用缓冲容量不足时按请求长度补齐`() {
        // 等价于原先 allocateFloatArray 的扩容行为：请求长度大于缓冲容量时按请求长度分配
        val slice = floatArrayOf(1f).sliceForSegment(length = 3)
        assertEquals(3, slice.size)
        assertEquals(listOf(1f, 0f, 0f), slice.toList())
    }

    @Test
    fun `切片长度为负时返回空数组`() {
        assertEquals(0, floatArrayOf(1f, 2f).sliceForSegment(-1).size)
    }
}
