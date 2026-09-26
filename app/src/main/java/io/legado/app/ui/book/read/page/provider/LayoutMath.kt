package io.legado.app.ui.book.read.page.provider

import kotlin.math.roundToInt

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

/**
 * 按分割比例换算出的左右四角厚度（位图像素，返回 `[左, 右]`），并按 [limit] 夹一次。
 *
 * 与 `TextLine.drawNineSlice` 的切分口径一致（含"强制模式按可用空间夹一次"这一步），
 * 供排版阶段估算"强制"策略要给邻字让出多少空间——两边用量必须一致，否则推开的距离
 * 与背景实际外扩量对不上。这里收的是位图尺寸而不是 `Bitmap`，以便脱离 Android 测试。
 */
internal fun nineSliceSideWidth(
    bitmapWidth: Int,
    npLeft: Float,
    npRight: Float,
    limit: Float,
): FloatArray {
    if (bitmapWidth <= 0) return floatArrayOf(0f, 0f)
    val rightCutX = bitmapWidth - (bitmapWidth * npRight.coerceIn(0f, 1f)).roundToInt()
    val leftCutX = (bitmapWidth * npLeft.coerceIn(0f, 1f)).roundToInt().coerceAtMost(rightCutX)
    return floatArrayOf(
        leftCutX.toFloat().coerceAtMost(limit),
        (bitmapWidth - rightCutX).toFloat().coerceAtMost(limit),
    )
}

internal fun computeNeighborPush(
    text: CharSequence,
    segments: List<BleedSegment>,
    /** 正文文字大小（px），用于把 np 比例与手动间距换算成像素 */
    textSize: Float,
    /** 正文字距（px），即 paint.letterSpacing * textSize，由调用方算好 */
    bodySpacing: Float,
    /** 段落首行的缩进长度（0 = 无缩进），左邻字落在缩进里时改用"整段右移" */
    indentLength: Int = 0,
    /** 该行文字是否紧贴正文列左边界（行首匹配时要把整行右移，见 [NeighborPush.lineStartAdd]） */
    lineStartAligned: Boolean = false,
    /** 该行文字是否紧贴正文列右边界（行末匹配时要把整行左移，见 [NeighborPush.lineEndSub]） */
    lineEndAligned: Boolean = false,
    /** 第 index 个字符的推进宽度（px） */
    advance: (Int) -> Float,
    /** 第 index 个字符的字形墨迹边界（px），用于扣除邻字已有的空隙 */
    inkBounds: (Int) -> InkBounds,
    /** 九宫格背景图左右四角厚度 [左, 右]（px）；返回 null 表示该段背景图不可用，整段跳过 */
    sideWidth: (BleedSegment) -> FloatArray?,
): NeighborPush? {
    if (segments.isEmpty()) return null
    val push = NeighborPush(FloatArray(text.length), FloatArray(text.length))

    /** 邻字与匹配区之间已有的空隙：左侧看邻字的右侧空，右侧看邻字的左侧空 */
    fun bearing(index: Int, isLeftNeighbor: Boolean): Float {
        if (text[index].isWhitespace()) return advance(index)
        val bounds = inkBounds(index)
        return if (isLeftNeighbor) {
            (advance(index) - bounds.right).coerceAtLeast(0f)
        } else {
            (-bounds.left).toFloat().coerceAtLeast(0f)
        }
    }

    var applied = false
    segments.forEach { segment ->
        // 背景图不可用时整段跳过：此时 spacingLeft/spacingRight 也不参与计算，
        // 与旧实现「拿不到位图就 return@forEach」保持一致
        val sides = sideWidth(segment) ?: return@forEach
        val spacingLeft = segment.spacingLeft * textSize
        val spacingRight = segment.spacingRight * textSize
        // 左侧：把匹配区连同背景一起往右挪，邻字不动
        if (segment.start > 0) {
            val index = segment.start - 1
            if (indentLength > 0 && index < indentLength) {
                // 段首缩进：外扩量加在最后一个缩进字上，缩进后的文字整体右移，背景的左侧边缘
                // 就落在缩进后的文字起始位置（与匹配文字的距离 = 外扩量，保持不变）
                val extra = (sides[0] + spacingLeft).coerceAtLeast(0f)
                if (extra > 0f) {
                    val target = indentLength - 1
                    push.widthAdd[target] = maxOf(push.widthAdd[target], extra)
                    push.indentAdd = maxOf(push.indentAdd, extra)
                    applied = true
                }
            } else {
                val size = (sides[0] + spacingLeft + bodySpacing - bearing(index, true))
                    .coerceAtLeast(0f)
                if (size > 0f) {
                    push.widthAdd[index] = maxOf(push.widthAdd[index], size)
                    applied = true
                }
            }
        } else if (lineStartAligned) {
            // 匹配从本行第一列开始（标题左对齐）：左侧没有列可以加宽，外扩量交给整行起始偏移，
            // 背景的左侧边缘就落在文字起始位置（与匹配文字的距离 = 外扩量，保持不变）
            val extra = (sides[0] + spacingLeft).coerceAtLeast(0f)
            if (extra > 0f) {
                push.lineStartAdd = maxOf(push.lineStartAdd, extra)
                applied = true
            }
        }
        // 右侧：加在匹配区最后一个字上（它后面的字才会被推开），因此记下要扣回背景的量
        if (segment.end < text.length) {
            val index = segment.end - 1
            val size = (sides[1] + spacingRight + bodySpacing - bearing(segment.end, false))
                .coerceAtLeast(0f)
            if (size > 0f) {
                push.widthAdd[index] = maxOf(push.widthAdd[index], size)
                push.trimEnd[index] = maxOf(push.trimEnd[index], size)
                applied = true
            }
        } else if (lineEndAligned) {
            // 匹配到本行最后一列（标题右对齐最常见）：右侧没有列可以加宽，外扩量从整行起始
            // 偏移里扣掉，背景的右侧边缘就落在文字结束位置（与匹配文字的距离 = 外扩量，保持不变）
            val extra = (sides[1] + spacingRight).coerceAtLeast(0f)
            if (extra > 0f) {
                push.lineEndSub = maxOf(push.lineEndSub, extra)
                applied = true
            }
        }
    }
    return push.takeIf { applied }
}

/**
 * 一个字符的字形墨迹边界（px）。左边界通常为 0 或负值，右边界通常等于推进宽度。
 *
 * 用具名类型而不是裸 IntArray，是为了让 `-bounds.left` 这类符号运算不至于靠下标记忆。
 */
internal data class InkBounds(val left: Int, val right: Int)

/**
 * "邻字外推"的结果。
 *
 * [widthAdd] 参与断行与两端对齐：加在**邻字自己**的推进量上，所以剩下的文字仍然整齐；
 * [trimEnd] 记录加在"匹配区最后一个字"上的那份，建列时要从列末尾扣掉——否则背景会跟着
 * 一起变宽，等于没把邻字推开。
 */
internal class NeighborPush(val widthAdd: FloatArray, val trimEnd: FloatArray) {

    /**
     * 段首缩进额外让出的宽度：加在**最后一个缩进字**上，缩进后的文字整体右移。
     * 两端对齐的缩进列是按固定宽度重建的，读不到 [widthAdd]，所以额外带一份。
     */
    var indentAdd: Float = 0f

    /**
     * 行首额外右移量：匹配从**本行第一列**开始（行首没有邻字可推）时，把外扩量加到
     * 整行的起始偏移上，背景的左侧边缘就落在文字起始位置（见 [computeNeighborPush]）。
     */
    var lineStartAdd: Float = 0f

    /**
     * 行末额外左移量：匹配到**本行最后一列**（行末没有邻字可推）时，把外扩量从整行的
     * 起始偏移里扣掉，背景的右侧边缘就落在文字结束位置（见 [computeNeighborPush]）。
     */
    var lineEndSub: Float = 0f
}

/** 参与"邻字外推"计算的一段九宫格强制高亮（只保留与背景图外扩相关的字段） */
internal class BleedSegment(
    val start: Int,
    val end: Int,
    val bgImage: String,
    val spacingLeft: Float,
    val spacingRight: Float,
    val npLeft: Float,
    val npRight: Float,
)
