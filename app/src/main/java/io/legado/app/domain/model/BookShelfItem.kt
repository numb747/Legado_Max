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
 * ## 对 `data` 包唯一的依赖
 *
 * [readConfig] 保留 `Book.ReadConfig` 原始类型（因此本文件仍 import `Book`）：
 * 它是纯值对象、无 IO，被阅读进度与阅读模拟直接使用，为它再造一层模型没有收益。
 * 除此之外本文件不使用 `Book` 的任何其他成员，也**不对外引出** `Book`——
 * 「转成 `Book` 打开阅读界面」的转换放在 UI 包（`ui/main/bookshelf/BookShelfItemMapping.kt`），
 * 因为它会把实体带进调用链，不该由 `domain` 层提供。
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
 * 书架管理页的搜索匹配，字段口径与 `Book.contains` 一致：
 * 书名、作者、书源名、书源地址、分类、简介。
 *
 * 原先管理页用 `Book.contains`；列表改用本模型后无法复用那个扩展（它挂在实体上），
 * 所以在这里重建同一口径，避免搜索行为随改类型而变化。
 */
fun BookShelfItem.matches(word: String?): Boolean {
    if (word.isNullOrEmpty()) return true
    return name.contains(word) ||
        author.contains(word) ||
        originName.contains(word) ||
        origin.contains(word) ||
        kind?.contains(word) == true ||
        intro?.contains(word) == true
}
