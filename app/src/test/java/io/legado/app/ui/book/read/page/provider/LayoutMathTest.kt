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

    // ---------------- computeNeighborPush ----------------

    /**
     * 邻字外推测试用的假测量环境。
     *
     * 每个字符推进宽度固定 20，字形墨迹边界固定 [0, 20]（即推进宽度与墨迹宽度相等）。
     * 这样 bearing 的取值是确定的：左侧邻字看右侧空 = 20 - 20 = 0，右侧邻字看左侧空 = 0。
     * 九宫格四角厚度默认 [10, 10]，可由用例覆盖。
     */
    private class FakeMetrics(
        private val sides: FloatArray? = floatArrayOf(10f, 10f),
        private val advancePerChar: Float = 20f,
        private val inkLeft: Int = 0,
        private val inkRight: Int = 20,
    ) {
        /** 被询问过侧宽的段数，用于断言「背景图不可用」路径确实走了一遍 */
        var sideWidthCallCount = 0

        fun sideWidth(segment: BleedSegment): FloatArray? {
            sideWidthCallCount++
            return sides
        }

        fun advance(index: Int) = advancePerChar
        fun inkBounds(index: Int) = InkBounds(inkLeft, inkRight)
    }

    private fun segment(
        start: Int,
        end: Int,
        spacingLeft: Float = 0f,
        spacingRight: Float = 0f,
    ) = BleedSegment(
        start = start,
        end = end,
        bgImage = "bg.png",
        spacingLeft = spacingLeft,
        spacingRight = spacingRight,
        npLeft = 0.2f,
        npRight = 0.2f,
    )

    private fun push(
        text: String,
        segments: List<BleedSegment>,
        metrics: FakeMetrics = FakeMetrics(),
        indentLength: Int = 0,
        lineStartAligned: Boolean = false,
        lineEndAligned: Boolean = false,
        bodySpacing: Float = 0f,
    ) = computeNeighborPush(
        text = text,
        segments = segments,
        textSize = 20f,
        bodySpacing = bodySpacing,
        indentLength = indentLength,
        lineStartAligned = lineStartAligned,
        lineEndAligned = lineEndAligned,
        advance = metrics::advance,
        inkBounds = metrics::inkBounds,
        sideWidth = metrics::sideWidth,
    )

    @Test
    fun `没有强制段时不产生外推`() {
        assertNull(push("abcd", emptyList()))
    }

    @Test
    fun `左邻字按四角厚度加手动间距再扣除已有空隙`() {
        // 左侧邻字在 index 1，四角厚度 10 + 间距 0 + 字距 0 - 右侧空 0 = 10
        val result = push("abcd", listOf(segment(start = 2, end = 4)))
        assertEquals(10f, result?.widthAdd?.get(1))
        // 右侧邻字不存在（end == text.length）且非行末对齐，右侧不产生
        assertEquals(0f, result?.widthAdd?.get(3))
    }

    @Test
    fun `右邻字按最后一列的厚度给出并同时记入 trimEnd`() {
        // 段在 [0,2)：start == 0 所以左侧分支不进；右侧加在段末字符 index 1 上，
        // 右邻字左侧空 = 0，四角厚度 10 - 0 = 10
        val result = push("abcd", listOf(segment(start = 0, end = 2)))
        assertEquals(10f, result?.widthAdd?.get(1))
        // trimEnd 记录同一份量，供列末尾扣回背景用；它只在右侧分支被写入
        assertEquals(10f, result?.trimEnd?.get(1))
    }

    @Test
    fun `段首缩进时外推量加在最后一个缩进字上`() {
        // 进缩进分支的条件是 start > 0 且左邻字落在缩进里（index < indentLength）。
        // 文本前两位是全角空格缩进，段取 [1, 6)，左邻字 index 0 落在长度 2 的缩进里。
        val result = push(
            text = "\u3000\u3000abcd",
            segments = listOf(segment(start = 1, end = 6)),
            indentLength = 2,
        )
        // 加在最后一个缩进字（index 1）上，并单独带一份 indentAdd 供两端对齐重建缩进列时补上
        assertEquals(10f, result?.widthAdd?.get(1))
        assertEquals(10f, result?.indentAdd)
        // 没有落到缩进之后的正文列上
        assertEquals(0f, result?.widthAdd?.get(2))
    }

    @Test
    fun `段首匹配且行首对齐时外推量交给整行起始偏移`() {
        val result = push(
            text = "abcd",
            segments = listOf(segment(start = 0, end = 2)),
            lineStartAligned = true,
        )
        assertEquals(10f, result?.lineStartAdd)
        assertEquals(0f, result?.widthAdd?.get(0))
    }

    @Test
    fun `段首匹配但行首不对齐时左侧不产生外推`() {
        val result = push("abcd", listOf(segment(start = 0, end = 2)))
        // segment.start == 0 且 lineStartAligned == false：左侧没有可推的邻字，也不该右移整行
        assertEquals(0f, result?.lineStartAdd)
        assertEquals(0f, result?.widthAdd?.get(0))
    }

    @Test
    fun `段末匹配且行末对齐时外推量从整行起始偏移里扣掉`() {
        val result = push(
            text = "abcd",
            segments = listOf(segment(start = 2, end = 4)),
            lineEndAligned = true,
        )
        assertEquals(10f, result?.lineEndSub)
        // 右侧没有邻字列可以加宽
        assertEquals(0f, result?.widthAdd?.get(3))
    }

    @Test
    fun `背景图不可用时整段跳过且间距不参与计算`() {
        // sides 为 null 模拟背景图加载失败：此时 spacingLeft 也不该被用上
        val metrics = FakeMetrics(sides = null)
        val result = push(
            text = "abcd",
            segments = listOf(segment(start = 2, end = 4, spacingLeft = 50f)),
            metrics = metrics,
        )
        assertNull(result)
        assertEquals(1, metrics.sideWidthCallCount)
    }

    @Test
    fun `多个段写同一列时取较大值而不是相加`() {
        // 两段都把外推量写到 index 2：段 A 的段末列（右侧分支）与段 B 的左侧邻字列。
        // 用不同的手动间距让两段算出不同值，才能验证是 maxOf 而不是相加。
        // 注意 spacingLeft 是比例而非像素，函数内会乘 textSize（20）：
        // 0.25 → 5px，所以段 B 的量是 10 + 5 = 15。
        val result = push(
            text = "abcdef",
            segments = listOf(
                segment(start = 0, end = 3), // 右侧写 index 2：厚度 10
                segment(start = 3, end = 5, spacingLeft = 0.25f), // 左侧写 index 2：10 + 5 = 15
            ),
        )
        // 15（较大者）而不是 25（相加）
        assertEquals(15f, result?.widthAdd?.get(2))
    }

    @Test
    fun `字距计入段末列的外推量`() {
        val withSpacing = push(
            text = "abcd",
            segments = listOf(segment(start = 2, end = 4)),
            bodySpacing = 5f,
        )
        // 左侧：10 + 5 - 0 = 15
        assertEquals(15f, withSpacing?.widthAdd?.get(1))
    }

    @Test
    fun `全部外推量为零时才不产生结果`() {
        // 四角厚度 0 + 间距 0 + 字距 0 - 已有空隙 0 = 0，唯一一段不产生外推 → null
        val zero = FakeMetrics(sides = floatArrayOf(0f, 0f))
        assertNull(push("abcd", listOf(segment(start = 2, end = 4)), metrics = zero))
        // 一段为零、另一段非零：仍要返回结果（锁住 applied 标志，而不是「恰好全零」）
        val mixed = push(
            text = "abcdef",
            segments = listOf(
                segment(start = 1, end = 2), // 左侧邻字 index 0，正常产生
                segment(start = 4, end = 5), // 右侧邻字 index 5 在末尾，非行末对齐 → 不产生
            ),
        )
        assertTrue("有任一段产生外推就应返回结果", mixed != null)
        assertTrue("index 0 应被加宽", (mixed?.widthAdd?.get(0) ?: 0f) > 0f)
    }

    @Test
    fun `空白邻字的字形空隙按整个推进宽度算`() {
        // 非空白邻字：bearing = 推进宽度 - 墨迹右边界 = 20 - 20 = 0，外推量 = 厚度 10
        val nonBlank = push("axbd", listOf(segment(start = 2, end = 4)))
        assertEquals(10f, nonBlank?.widthAdd?.get(1))
        // 空白邻字：bearing 直接取推进宽度 20（不去查墨迹），10 - 20 被夹到 0，
        // 空白邻字本身因此拿不到任何外推
        val blank = push("a bd", listOf(segment(start = 2, end = 4)))
        assertTrue("空白邻字的这一列不应被加宽", (blank?.widthAdd?.get(1) ?: 0f) == 0f)
    }

    @Test
    fun `字形墨迹边界影响两侧空隙的扣除量`() {
        // 推进宽度 20、墨迹 [0, 20] 时两侧空隙都是 0，外推量 = 厚度 10
        val tight = push("abcd", listOf(segment(start = 2, end = 4)))
        assertEquals(10f, tight?.widthAdd?.get(1))
        // 墨迹右边界收到 15（字符右侧留 5px 空）：左侧邻字外推量 = 10 - 5 = 5
        val loose = push(
            text = "abcd",
            segments = listOf(segment(start = 2, end = 4)),
            metrics = FakeMetrics(inkRight = 15),
        )
        assertEquals(5f, loose?.widthAdd?.get(1))
    }
}
