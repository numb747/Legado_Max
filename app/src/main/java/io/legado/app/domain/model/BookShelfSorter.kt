package io.legado.app.domain.model

import io.legado.app.data.entities.Book
import io.legado.app.utils.cnCompare

/**
 * 书架排序方式。取值与 `AppConfig.getBookSortByGroupId` 的既有口径一致。
 */
enum class BookShelfSort {
    /**
     * 不做内存排序，沿用查询返回的顺序。
     *
     * **只对 SQL 里已带 `ORDER BY durChapterTime DESC` 的查询成立**。
     * `flowByGroup` 委托的 9 个子查询里只有 `flowAll` 与 `flowUpdateError` 带
     * `ORDER BY`，其余 7 个（`flowRoot` / `flowAudio` / `flowVideo` / `flowLocal` /
     * `flowNetNoGroup` / `flowLocalNoGroup` / `flowByUserGroup`）都没有排序，
     * 那条路径必须用 [DURATION_TIME]。
     */
    NONE,

    /** 显式按最近阅读时间倒序，供查询本身未排序的路径使用 */
    DURATION_TIME,

    LATEST_CHAPTER_TIME,
    NAME,
    ORDER,
    COMPREHENSIVE,
    AUTHOR,
    ;

    companion object {
        /**
         * 由分组配置换算。[queryOrdered] 说明该查询在 SQL 里是否已按
         * `durChapterTime DESC` 排序——`flowShelfByGroup` 委托的子查询**全部**带
         * `ORDER BY`，而 `flowByGroup` 的 9 个子查询里只有 2 个带。
         *
         * [configuredSort] 是 `BookGroup.getRealBookSort` 解析后的值（-1「跟随全局」
         * 已被解析）。0/负数/越界值落到「沿用查询顺序」还是「显式按阅读时间倒序」，
         * 取决于查询本身排没排——这正是改造前两个书架列表页与书架管理页的既有差异，
         * 不能抹平。
         *
         * 5（按作者）只在样式 1 的历史口径里存在。
         */
        fun fromGroupSort(configuredSort: Int, queryOrdered: Boolean): BookShelfSort = when (configuredSort) {
            1 -> LATEST_CHAPTER_TIME
            2 -> NAME
            3 -> ORDER
            4 -> COMPREHENSIVE
            5 -> AUTHOR
            else -> if (queryOrdered) NONE else DURATION_TIME
        }
    }
}

/**
 * 书架列表的排序口径。
 *
 * 这段逻辑原先在三个地方各写一遍（样式 1 的 `BooksFragment`、样式 2 的
 * `BookshelfFragment2`、书架管理页的 `BookshelfManageActivity`），三份的分支数
 * 还不一致（只有 `BooksFragment` 有「按作者」档）。
 *
 * ## 实现要点
 *
 * 书架有两条取数路径且返回类型不同：列表页走 `flowShelfByGroup`（SQL 投影
 * [BookShelfItem]），书架管理页走 `flowByGroup`（完整 [Book] 实体，需要可编辑）。
 * 两个类型上都要取同样的 5 个排序字段，所以先把它们收敛成 [SortKeys]，再对
 * [SortKeys] 定义**一次**比较器——避免「七个档位的 `when` 在文件里写两遍」。
 *
 * 比较器用 [Comparator] 而不是让键实现 `Comparable`：后者需要在键类型里协变
 * （`Comparable<*>` 转 `Comparable<Any>`）并加 `@Suppress("UNCHECKED_CAST")`，
 * 而 `Comparator` 可以按字段直接构造，书名的拼音序也只需在构造函数里调
 * [cnCompare]——直接 `sortedBy { it.name }` 走的是 UTF-16 码点序，中文会排乱。
 */
object BookShelfSorter {

    /**
     * 按 [sort] 排序投影类型（书架列表页）。
     *
     * [BookShelfSort.NONE] 返回原序：SQL 已排好，内存再排一次既浪费又会让同毫秒的
     * 书顺序抖动。
     */
    fun sort(books: List<BookShelfItem>, sort: BookShelfSort): List<BookShelfItem> = sortBy(books, sort) { it.sortKeys() }

    /**
     * 按 [sort] 排序完整实体（书架管理页）。
     *
     * 与 [sort] 共用同一份比较器；「默认档该不该显式排」这层差异由
     * [BookShelfSort.fromGroupSort] 的 `queryOrdered` 参数承担，不在这里分叉。
     */
    fun sortBooks(books: List<Book>, sort: BookShelfSort): List<Book> = sortBy(books, sort) { it.sortKeys() }

    private fun <T> sortBy(
        items: List<T>,
        sort: BookShelfSort,
        keysOf: (T) -> SortKeys,
    ): List<T> = when (sort) {
        // SQL 已排好序：内存再排一遍既浪费，又会让同毫秒的书顺序抖动
        BookShelfSort.NONE -> items

        BookShelfSort.DURATION_TIME -> items.sortedByDescending { keysOf(it).durChapterTime }

        else -> items.sortedWith(comparatorOf(sort, keysOf))
    }

    /** 除 [BookShelfSort.NONE] / [BookShelfSort.DURATION_TIME] 外的档位比较器 */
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

        // 上面两个档在 sortBy 里已提前返回，这里仅为穷尽 when
        BookShelfSort.NONE, BookShelfSort.DURATION_TIME ->
            throw IllegalArgumentException("$sort 不走比较器排序")
    }
}

/**
 * 两个数据类型的排序字段集合。
 *
 * 存在的唯一目的是让比较器只写一次：`BookShelfItem` 与 `Book` 都取这 5 个字段，
 * 收敛到这里之后就不需要为两个类型各写一份逐档 `when`。
 */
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

private fun Book.sortKeys() = SortKeys(
    latestChapterTime = latestChapterTime,
    durChapterTime = durChapterTime,
    name = name,
    author = author,
    order = order,
)
