package io.legado.app.domain.model

import io.legado.app.utils.cnCompare

/**
 * 书架排序方式。取值与 `AppConfig.getBookSortByGroupId` 的既有口径一致。
 */
enum class BookShelfSort {
    /**
     * 不做内存排序，沿用查询返回的顺序。
     *
     * 现在三条取数路径（两个书架列表页、书架管理页）都走 `flowShelfByGroup` 系列，
     * 其子查询**全部**带 `ORDER BY durChapterTime DESC`，所以这是「默认档」的正解。
     *
     * 历史说明：管理页原先走 `flowByGroup`（完整实体），其 9 个子查询里只有 2 个带
     * `ORDER BY`，所以那条路径的默认档必须显式按 `durChapterTime` 倒序。管理页改用
     * 轻量查询后该分支不再存在，相应的 `DURATION_TIME` 档已删除。
     */
    NONE,

    LATEST_CHAPTER_TIME,
    NAME,
    ORDER,
    COMPREHENSIVE,
    AUTHOR,
    ;

    companion object {
        /**
         * 由分组配置换算。[configuredSort] 是 `BookGroup.getRealBookSort` 解析后的值
         * （-1「跟随全局」已被解析）。
         *
         * 0 / 负数 / 越界值一律落到 [NONE]（沿用 SQL 的 `durChapterTime DESC` 顺序）——
         * 三条取数路径的查询都已在 SQL 里排好序。
         *
         * 5（按作者）只在样式 1 的历史口径里存在。
         */
        fun fromGroupSort(configuredSort: Int): BookShelfSort = when (configuredSort) {
            1 -> LATEST_CHAPTER_TIME
            2 -> NAME
            3 -> ORDER
            4 -> COMPREHENSIVE
            5 -> AUTHOR
            else -> NONE
        }
    }
}

/**
 * 书架列表的排序口径。
 *
 * 这段逻辑原先在三个 UI 类里各写一遍（样式 1 的 `BooksFragment`、样式 2 的
 * `BookshelfFragment2`、书架管理页的 `BookshelfManageActivity`），三份的分支数
 * 还不一致（只有 `BooksFragment` 有「按作者」档）。收敛成单一实现后由
 * [BookshelfRepository][io.legado.app.data.repository.BookshelfRepository] 调用。
 *
 * ## 实现要点
 *
 * 比较器用 [Comparator] 而不是让键实现 `Comparable`：后者需要在键类型里协变
 * （`Comparable<*>` 转 `Comparable<Any>`）并加 `@Suppress("UNCHECKED_CAST")`，
 * 而 `Comparator` 可以按字段直接构造，书名的拼音序也只需在构造函数里调
 * [cnCompare]——直接 `sortedBy { it.name }` 走的是 UTF-16 码点序，中文会排乱。
 */
object BookShelfSorter {

    /**
     * 按 [sort] 排序。
     *
     * [BookShelfSort.NONE] 返回原序：SQL 已排好，内存再排一次既浪费又会让同毫秒的
     * 书顺序抖动。
     */
    fun sort(books: List<BookShelfItem>, sort: BookShelfSort): List<BookShelfItem> =
        sortBy(books, sort) { it.sortKeys() }

    private fun <T> sortBy(
        items: List<T>,
        sort: BookShelfSort,
        keysOf: (T) -> SortKeys,
    ): List<T> = when (sort) {
        // SQL 已排好序：内存再排一遍既浪费，又会让同毫秒的书顺序抖动
        BookShelfSort.NONE -> items

        else -> items.sortedWith(comparatorOf(sort, keysOf))
    }

    /** 除 [BookShelfSort.NONE] 外的档位比较器 */
    private fun <T> comparatorOf(
        sort: BookShelfSort,
        keysOf: (T) -> SortKeys,
    ): Comparator<T> = when (sort) {
        BookShelfSort.LATEST_CHAPTER_TIME ->
            compareByDescending { keysOf(it).latestChapterTime }

        BookShelfSort.NAME ->
            Comparator { a, b -> keysOf(a).name.cnCompare(keysOf(b).name) }

        BookShelfSort.ORDER ->
            compareBy { keysOf(it).order }

        // 综合排序：取「最近更新章节时间」与「最近阅读时间」的较大者（issue #3192）
        BookShelfSort.COMPREHENSIVE ->
            compareByDescending { keysOf(it).let { k -> maxOf(k.latestChapterTime, k.durChapterTime) } }

        BookShelfSort.AUTHOR ->
            Comparator { a, b -> keysOf(a).author.cnCompare(keysOf(b).author) }

        // NONE 在 sortBy 里已提前返回，这里仅为穷尽 when
        BookShelfSort.NONE -> throw IllegalArgumentException("$sort 不走比较器排序")
    }
}

/** 排序字段集合 */
private data class SortKeys(
    val latestChapterTime: Long,
    val durChapterTime: Long,
    val name: String,
    val author: String,
    val order: Int,
)

private fun BookShelfItem.sortKeys() = SortKeys(
    latestChapterTime = latestChapterTime,
    durChapterTime = durChapterTime,
    name = name,
    author = author,
    order = order,
)
