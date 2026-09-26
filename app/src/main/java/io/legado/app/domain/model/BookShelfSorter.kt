package io.legado.app.domain.model

import io.legado.app.data.dao.BookShelfDisplay
import io.legado.app.utils.cnCompare

/**
 * 书架排序方式。取值与 `AppConfig.getBookSortByGroupId` 的既有口径一致，
 * [DEFAULT] 代表「沿用 SQL 的 `durChapterTime DESC`」。
 */
enum class BookShelfSort {
    /** SQL 已按 durChapterTime DESC 排好，无需再排 */
    DEFAULT,
    LATEST_CHAPTER_TIME,
    NAME,
    ORDER,
    COMPREHENSIVE,
    AUTHOR,
    ;

    companion object {
        /**
         * 由分组的排序配置换算。
         *
         * 传入的是 `BookGroup.getRealBookSort` 解析后的值（-1「跟随全局」已被解析）。
         * 5（按作者）只在样式 1 的历史口径里存在，其余入口落到 [DEFAULT]——这是既有行为。
         */
        fun of(configuredSort: Int): BookShelfSort = when (configuredSort) {
            1 -> LATEST_CHAPTER_TIME
            2 -> NAME
            3 -> ORDER
            4 -> COMPREHENSIVE
            5 -> AUTHOR
            else -> DEFAULT
        }
    }
}

/**
 * 书架列表的排序口径。
 *
 * 这段逻辑原先在三个地方各写一遍（样式 1 的 `BooksFragment`、样式 2 的
 * `BookshelfFragment2`、书架管理页的 `BookshelfManageActivity`），三份的分支数
 * 还不一致（只有 `BooksFragment` 有「按作者」档）。收敛到这里之后口径只有一处，
 * 且可脱离 Android 环境测试。
 */
object BookShelfSorter {

    /**
     * 按 [sort] 排序。
     *
     * [BookShelfSort.DEFAULT] 返回原序：SQL 已按 `durChapterTime DESC` 排好，
     * 内存里再排一次既浪费也不稳定（同毫秒的多本书顺序会变）。
     */
    fun sort(books: List<BookShelfDisplay>, sort: BookShelfSort): List<BookShelfDisplay> = when (sort) {
        BookShelfSort.DEFAULT -> books

        BookShelfSort.LATEST_CHAPTER_TIME -> books.sortedByDescending { it.latestChapterTime }

        BookShelfSort.NAME -> books.sortedWith { o1, o2 -> o1.name.cnCompare(o2.name) }

        BookShelfSort.ORDER -> books.sortedBy { it.order }

        // 综合排序：取「最近更新章节时间」与「最近阅读时间」的较大者（issue #3192）
        BookShelfSort.COMPREHENSIVE -> books.sortedByDescending {
            maxOf(it.latestChapterTime, it.durChapterTime)
        }

        BookShelfSort.AUTHOR -> books.sortedWith { o1, o2 -> o1.author.cnCompare(o2.author) }
    }
}
