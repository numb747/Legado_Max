package io.legado.app.domain.model

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.StringUtils
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

/**
 * 书架列表里的一本书。
 *
 * 由 `data.dao.BookShelfDisplay`（SQL 投影）映射而来，字段一一对应。存在的意义是
 * **让 UI 层不必 import `data` 包**（`repository-rules.md` §3.1：ViewModel 禁止
 * import `data.dao` / `data.entities`，Entity 不能出 `data/`）。
 *
 * 一并搬来的还有原先定义在 `BookShelfDisplay` 上的派生行为（阅读进度、未读章数、
 * 简介纯文本等）——它们是展示逻辑，本来就属于这里。
 *
 * [readConfig] 保留 `Book.ReadConfig` 原始类型：它在阅读进度计算与阅读模拟里被
 * 大量使用，为它再造一层模型没有收益，且 `Book.ReadConfig` 是纯值对象。
 * 这是**有意的例外**，登记在此以免后来者以为是遗漏。
 */
data class BookShelfItem(
    val bookUrl: String,
    val origin: String,
    val originName: String,
    val name: String,
    val author: String,
    val kind: String?,
    val customTag: String?,
    val intro: String?,
    val customIntro: String?,
    val coverUrl: String?,
    val customCoverUrl: String?,
    val wordCount: String?,
    val type: Int,
    val group: Long,
    val latestChapterTitle: String?,
    val latestChapterTime: Long,
    val lastCheckCount: Int,
    val totalChapterNum: Int,
    val durChapterTitle: String?,
    val durChapterIndex: Int,
    val durChapterPos: Int,
    val durChapterTime: Long,
    val canUpdate: Boolean,
    val order: Int,
    val readConfig: Book.ReadConfig?,
) {

    val isLocal: Boolean
        get() {
            if (type == 0) {
                return origin == BookType.localTag || origin.startsWith(BookType.webDavTag)
            }
            return type and BookType.local > 0
        }

    val isAudio: Boolean
        get() = type and BookType.audio > 0

    val isVideo: Boolean
        get() = type and BookType.video > 0

    val isImage: Boolean
        get() = type and BookType.image > 0

    fun getDisplayCover(): String? = if (customCoverUrl.isNullOrEmpty()) coverUrl else customCoverUrl

    fun getDisplayIntro(): String? = if (customIntro.isNullOrEmpty()) intro else customIntro

    /**
     * 获取简介的纯文本内容，用于书架列表等仅支持纯文本的场景。
     * 处理带格式标记的简介：`<usehtml>`、`<md>`、`<useweb>`
     */
    fun getDisplayIntroPlainText(): String {
        val displayIntro = getDisplayIntro()?.trim() ?: return ""
        return when {
            displayIntro.startsWith("<useweb>") || displayIntro.startsWith("<usehtml>") -> {
                val html = displayIntro.substringAfter('>')
                HtmlFormatter.formatToPlainText(html)
            }

            displayIntro.startsWith("<md>") -> {
                val md = displayIntro.removePrefix("<md>")
                StringUtils.removeMdFormat(md)
            }

            else -> displayIntro
        }
    }

    fun getUnreadChapterNum(): Int = max(simulatedTotalChapterNum() - durChapterIndex - 1, 0)

    /**
     * 阅读进度 0..1；null = 未读（从未打开）。
     * 单章书（总章 <= 1）已读即 1f（无章内位置信息时的兜底）；
     * 多章书按章节索引占比计算。供书架"显示阅读进度"使用。
     */
    fun readProgress(): Float? {
        if (durChapterIndex == 0 && durChapterPos == 0) return null
        if (totalChapterNum <= 1) return 1f
        return (durChapterIndex.toFloat() / (totalChapterNum - 1)).coerceIn(0f, 1f)
    }

    private fun simulatedTotalChapterNum(): Int {
        if (!readSimulating()) return totalChapterNum
        val startDate = readConfig?.startDate ?: return totalChapterNum
        val daysPassed = ChronoUnit.DAYS.between(startDate, LocalDate.now()).toInt() + 1
        val chaptersToUnlock =
            max(0, (readConfig?.startChapter ?: 0) + (daysPassed * (readConfig?.dailyChapters ?: 0)))
        return min(totalChapterNum, chaptersToUnlock)
    }

    private fun readSimulating(): Boolean = readConfig?.readSimulating == true
}

/**
 * 转换为最小化 [Book] 对象，用于书架点击打开阅读界面。
 *
 * 包含 `startActivityForBook` 所需的全部字段（type、origin、bookUrl），
 * 但省略了 tocUrl、charset 等阅读界面内部会自行加载的字段。
 *
 * 注意这个转换**把数据层类型带回 UI 调用链**（`Book` 是 entity），但调用点是
 * 「打开阅读界面」这个既有 API 边界，阅读界面本身依赖 `Book`，无法避免。
 */
fun BookShelfItem.toMinimalBook(): Book = Book(
    bookUrl = bookUrl,
    origin = origin,
    originName = originName,
    name = name,
    author = author,
    kind = kind,
    customTag = customTag,
    intro = intro,
    customIntro = customIntro,
    coverUrl = coverUrl,
    customCoverUrl = customCoverUrl,
    wordCount = wordCount,
    type = type,
    group = group,
    latestChapterTitle = latestChapterTitle,
    latestChapterTime = latestChapterTime,
    lastCheckCount = lastCheckCount,
    totalChapterNum = totalChapterNum,
    durChapterTitle = durChapterTitle,
    durChapterIndex = durChapterIndex,
    durChapterPos = durChapterPos,
    durChapterTime = durChapterTime,
    canUpdate = canUpdate,
    order = order,
    readConfig = readConfig,
)
