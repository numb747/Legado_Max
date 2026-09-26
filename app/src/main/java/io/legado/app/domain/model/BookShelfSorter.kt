package io.legado.app.domain.model

import io.legado.app.data.dao.BookShelfDisplay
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
     * `flowByGroup` 委托的子查询中 `flowAudio` / `flowLocal` / `flowVideo` 没有排序，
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

    /**
     * 该档是否降序。
     *
     * [NONE] 与 [DURATION_TIME] 不在此列：前者不排序，后者单独走 `sortedByDescending`
     * （它只按 durChapterTime 一列，没有键映射的开销）。
     */
    internal val isDescending: Boolean
        get() = this == LATEST_CHAPTER_TIME || this == COMPREHENSIVE

    companion object {
        /**
         * 由分组配置换算。[queryOrdered] 说明该查询在 SQL 里是否已按
         * `durChapterTime DESC` 排序（`flowShelfByGroup` 是，`flowByGroup` 否）。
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
 * ## 为什么按「排序键」而不是两个逐档 `when`
 *
 * 书架有两条取数路径且返回类型不同：列表页走 `flowShelfByGroup`（SQL 投影
 * [BookShelfDisplay]），书架管理页走 `flowByGroup`（完整 [Book] 实体，需要可编辑）。
 * 若照搬成两个逐档 `when`，七个档位会在同文件里重复两遍，改一档要同步改两处。
 * 所以这里只定义一次**排序键**，两个入口共用同一个泛型实现。
 *
 * 中文书名与作者必须走 [cnCompare]（拼音序），所以键类型取 `Comparable<Any>`。
 */
object BookShelfSorter {

    /**
     * 按 [sort] 排序投影类型（书架列表页）。
     *
     * [BookShelfSort.NONE] 返回原序：SQL 已排好，内存再排一次既浪费又会让同毫秒的
     * 书顺序抖动。
     */
    fun sort(books: List<BookShelfDisplay>, sort: BookShelfSort): List<BookShelfDisplay> = sortBy(books, sort) { keyOf(it, sort) }

    /**
     * 按 [sort] 排序完整实体（书架管理页）。
     *
     * 与 [sort] 共用同一份排序键口径；「默认档该不该显式排」这层差异由
     * [BookShelfSort.fromGroupSort] 的 `queryOrdered` 参数承担，不在这里分叉。
     */
    fun sortBooks(books: List<Book>, sort: BookShelfSort): List<Book> = sortBy(books, sort) { keyOf(it, sort) }

    private fun <T> sortBy(
        items: List<T>,
        sort: BookShelfSort,
        keyOf: (T) -> Comparable<*>,
    ): List<T> = when (sort) {
        // SQL 已排好序：内存再排一遍既浪费，又会让同毫秒的书顺序抖动
        BookShelfSort.NONE -> items

        BookShelfSort.DURATION_TIME -> items.sortedByDescending { keyOf(it) as Comparable<Any> }

        else -> items.sortedWith { a, b ->
            @Suppress("UNCHECKED_CAST")
            val result = (keyOf(a) as Comparable<Any>).compareTo(keyOf(b) as Comparable<Any>)
            if (sort.isDescending) -result else result
        }
    }

    /** 投影类型与实体共用的键口径：同一档位在两处必须取同一列 */
    private fun keyOf(item: BookShelfDisplay, sort: BookShelfSort): Comparable<*> = when (sort) {
        BookShelfSort.LATEST_CHAPTER_TIME -> item.latestChapterTime
        BookShelfSort.NAME -> item.name.cnKey()
        BookShelfSort.ORDER -> item.order
        BookShelfSort.COMPREHENSIVE -> maxOf(item.latestChapterTime, item.durChapterTime)
        BookShelfSort.AUTHOR -> item.author.cnKey()
        // NONE / DURATION_TIME 不走键排序，落到这里只是为了让 when 穷尽
        BookShelfSort.NONE, BookShelfSort.DURATION_TIME -> item.durChapterTime
    }

    private fun keyOf(item: Book, sort: BookShelfSort): Comparable<*> = when (sort) {
        BookShelfSort.LATEST_CHAPTER_TIME -> item.latestChapterTime
        BookShelfSort.NAME -> item.name.cnKey()
        BookShelfSort.ORDER -> item.order
        BookShelfSort.COMPREHENSIVE -> maxOf(item.latestChapterTime, item.durChapterTime)
        BookShelfSort.AUTHOR -> item.author.cnKey()
        BookShelfSort.NONE, BookShelfSort.DURATION_TIME -> item.durChapterTime
    }
}

/**
 * 中文排序用的包装：把比较逻辑收进类型，避免用「字符串自然序」这种错误默认值。
 *
 * 直接 `sortedBy { it.name }` 走的是 UTF-16 码点序，中文书名会排成乱序，
 * 必须用 [cnCompare]。
 */
private class CnKey(private val value: String) : Comparable<CnKey> {
    override fun compareTo(other: CnKey): Int = value.cnCompare(other.value)

    override fun equals(other: Any?): Boolean = other is CnKey && value == other.value
    override fun hashCode(): Int = value.hashCode()
}

private fun String.cnKey(): CnKey = CnKey(this)
