package io.legado.app.ui.book.read.page.provider

/**
 * 逐字排版用到的纯算术工具。
 *
 * 这些函数原先是 [TextChapterLayout] 的私有方法，只能靠整章排版间接验证，
 * 而命中最密集的几个 bug（命中字距在复用宽度缓存上越界、命中行行距未计入
 * 翻页判断）都落在这里。抽成顶层函数后可以脱离 Android 环境直接断言。
 *
 * 约定：[TextChapterLayout.floatArray] 是只增不减的复用缓冲，长度可能大于当前
 * 段落的文字长度，尾部残留上一段的数据。凡是按段落长度读取它的位置，都必须先
 * 经 [sliceForSegment] 收敛到精确长度——「缓冲恰好足够长」不能作为正确性前提。
 */

/**
 * 合并两份「额外宽度」数组（九宫格外推 + 命中字距），都为 null 时返回 null。
 *
 * 两份数组都按段落字符数构造，长度不等说明调用方算错了位置。旧实现取 `a.size`
 * 作输出长度、用 `getOrElse` 给 b 兜底，b 更长时会静默丢掉尾部；反过来 b 更短时
 * 又会把 a 多出来的部分当成有效值参与排版。
 */
internal fun mergeWidthAdd(a: FloatArray?, b: FloatArray?): FloatArray? = when {
    a == null -> b
    b == null -> a
    a.size != b.size -> throw IllegalArgumentException(
        "额外宽度数组长度不一致：$a ${a.size} 与 $b ${b.size}",
    )

    else -> FloatArray(a.size) { a[it] + b[it] }
}

/**
 * 命中行上下行距：取 [start, end) 范围内命中字符给出的上/下留白（px），无命中行为 (0, 0)。
 *
 * 同一行内上/下留白各取较大值；区间按半开处理，越界时向内收敛到样式数组范围。
 */
internal fun extractLineSpacing(
    charStyles: Array<CharStyle?>?,
    start: Int,
    end: Int,
): Pair<Float, Float> {
    if (charStyles == null || end <= start) return 0f to 0f
    var top = 0f
    var bottom = 0f
    for (index in start.coerceAtLeast(0) until minOf(end, charStyles.size)) {
        val style = charStyles[index] ?: continue
        if (!style.lineSpacingEnabled) continue
        if (style.lineSpacingTop > top) top = style.lineSpacingTop
        if (style.lineSpacingBottom > bottom) bottom = style.lineSpacingBottom
    }
    return top to bottom
}

/**
 * 段落首行的缩进长度；没有缩进（标题、用户把缩进设为 0、非段落开头）时返回 0。
 */
internal fun paragraphIndentLength(
    text: CharSequence,
    indent: String,
    isTitle: Boolean,
): Int {
    if (isTitle) return 0
    if (indent.isEmpty() || text.length <= indent.length) return 0
    return if (text.startsWith(indent)) indent.length else 0
}

/**
 * 是否应当结束当前页。-1f 是「强制换页」的哨兵值（章节收尾、图片段前后等）。
 */
internal fun needNewPage(requestHeight: Float, visibleHeight: Int): Boolean = requestHeight > visibleHeight || requestHeight == -1f

/**
 * 零宽字符：不占排版宽度，但仍占用一个字符位置（代理对、变体选择符等）。
 */
internal fun isZeroWidthChar(char: Char): Boolean {
    val code = char.code
    return code == 8203 || code == 8204 || code == 8205 || code == 8288
}

/**
 * 把只增不减的复用宽度缓冲收敛成与当前段落等长的数组。
 *
 * [FloatArray] 没有零拷贝切片，这里必然复制一次——相比复用缓冲省下的分配，
 * 换来的是「不会读到上一段残留的脏宽度」这一确定性，是值得的。
 *
 * [length] 大于缓冲容量时按 [length] 分配，等价于原先 [allocateFloatArray] 的扩容行为。
 */
internal fun FloatArray.sliceForSegment(length: Int): FloatArray {
    val size = maxOf(length, 0)
    val result = FloatArray(size)
    copyInto(result, endIndex = minOf(size, this.size))
    return result
}

/**
 * 按支持宽度测量的字符簇切分文本。
 *
 * 一个簇 = 起始字符 + 其后紧跟的所有「宽度为 0 且不是零宽字符」的字符（变体选择符、
 * 组合记号等），这样测量时能把变体选择符和它的基字符当成一个整体，避免 StaticLayout
 * 把基字符宽度单独算错。
 *
 * [widths] 必须是**与 [text] 等长**的宽度数组。旧实现接受「整段宽度数组 + 行内偏移」，
 * 用 `widths[start + i]` 按下标读取，语义本身正确；但这个签名让调用方难以看出「数组必须
 * 覆盖到 start + text.length」，而传进来的又是只增不减的复用缓冲，正确性于是依赖
 * 「缓冲恰好比需要的长」这一巧合。改为要求精确等长的数组，把契约显式化。
 */
internal fun measureTextSplit(
    text: String,
    widths: FloatArray,
): Pair<ArrayList<String>, ArrayList<Float>> {
    if (widths.size < text.length) {
        throw IllegalArgumentException("宽度数组长度 ${widths.size} 小于文本长度 ${text.length}")
    }
    val length = text.length
    var clusterCount = 0
    for (i in 0 until length) {
        if (widths[i] > 0) clusterCount++
    }
    val clusterWidths = ArrayList<Float>(clusterCount)
    val stringList = ArrayList<String>(clusterCount)
    var i = 0
    while (i < length) {
        val clusterBaseIndex = i++
        clusterWidths.add(widths[clusterBaseIndex])
        while (i < length && widths[i] == 0f && !isZeroWidthChar(text[i])) {
            i++
        }
        stringList.add(text.substring(clusterBaseIndex, i))
    }
    return stringList to clusterWidths
}
