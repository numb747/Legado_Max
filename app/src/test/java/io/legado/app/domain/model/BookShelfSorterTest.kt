package io.legado.app.domain.model

import io.legado.app.data.dao.BookShelfDisplay
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 书架排序口径的单元测试。
 *
 * 这段逻辑原先在三个 UI 类里各写一遍，三份的分支数还不一致（只有样式 1 的
 * `BooksFragment` 有「按作者」档）。收敛成纯函数后可以逐档断言。
 */
class BookShelfSorterTest {

    private fun display(
        name: String,
        author: String = "作者",
        latestChapterTime: Long = 0L,
        durChapterTime: Long = 0L,
        order: Int = 0,
    ) = BookShelfDisplay(
        bookUrl = "url://$name",
        origin = "origin",
        originName = "书源",
        name = name,
        author = author,
        kind = null,
        customTag = null,
        intro = null,
        customIntro = null,
        coverUrl = null,
        customCoverUrl = null,
        wordCount = null,
        type = 0,
        group = 0L,
        latestChapterTitle = null,
        latestChapterTime = latestChapterTime,
        lastCheckCount = 0,
        totalChapterNum = 0,
        durChapterTitle = null,
        durChapterIndex = 0,
        durChapterPos = 0,
        durChapterTime = durChapterTime,
        canUpdate = false,
        order = order,
        readConfig = null,
    )

    private fun book(
        name: String,
        author: String = "作者",
        latestChapterTime: Long = 0L,
        durChapterTime: Long = 0L,
        order: Int = 0,
    ) = io.legado.app.data.entities.Book(
        bookUrl = "url://$name",
        origin = "origin",
        originName = "书源",
        name = name,
        author = author,
        latestChapterTime = latestChapterTime,
        durChapterTime = durChapterTime,
        order = order,
    )

    private fun names(items: List<BookShelfDisplay>) = items.map { it.name }

    @Test
    fun `NONE 档保持原序不动`() {
        // SQL 已按 durChapterTime DESC 排好，内存再排不但是浪费，还会让同毫秒的书顺序抖动
        val items = listOf(
            display("甲", durChapterTime = 100L),
            display("乙", durChapterTime = 300L),
            display("丙", durChapterTime = 200L),
        )
        assertEquals(listOf("甲", "乙", "丙"), names(BookShelfSorter.sort(items, BookShelfSort.NONE)))
    }

    @Test
    fun `按最近阅读时间档显式倒序`() {
        // 供 flowByGroup 这类 SQL 未排序的查询使用：与 NONE 的差别就在于会不会真的排
        val items = listOf(
            display("甲", durChapterTime = 100L),
            display("乙", durChapterTime = 300L),
            display("丙", durChapterTime = 200L),
        )
        assertEquals(
            listOf("乙", "丙", "甲"),
            names(BookShelfSorter.sort(items, BookShelfSort.DURATION_TIME)),
        )
    }

    @Test
    fun `最近更新档按 latestChapterTime 倒序`() {
        val items = listOf(
            display("甲", latestChapterTime = 100L),
            display("乙", latestChapterTime = 300L),
            display("丙", latestChapterTime = 200L),
        )
        assertEquals(
            listOf("乙", "丙", "甲"),
            names(BookShelfSorter.sort(items, BookShelfSort.LATEST_CHAPTER_TIME)),
        )
    }

    @Test
    fun `综合档取最近更新与最近阅读的较大者`() {
        // 甲：更新 100 / 阅读 500 → 500（较新）
        // 乙：更新 400 / 阅读 0   → 400
        // 丙：更新 200 / 阅读 300 → 300
        val items = listOf(
            display("甲", latestChapterTime = 100L, durChapterTime = 500L),
            display("乙", latestChapterTime = 400L, durChapterTime = 0L),
            display("丙", latestChapterTime = 200L, durChapterTime = 300L),
        )
        assertEquals(
            listOf("甲", "乙", "丙"),
            names(BookShelfSorter.sort(items, BookShelfSort.COMPREHENSIVE)),
        )
    }

    @Test
    fun `自定义顺序档按 order 升序`() {
        val items = listOf(
            display("甲", order = 30),
            display("乙", order = 10),
            display("丙", order = 20),
        )
        assertEquals(
            listOf("乙", "丙", "甲"),
            names(BookShelfSorter.sort(items, BookShelfSort.ORDER)),
        )
    }

    @Test
    fun `按书名档使用中文比较`() {
        // cnCompare 走拼音序，所以「阿」在「波」前，而不是 UTF-16 码点序
        val items = listOf(display("波"), display("阿"), display("刺"))
        assertEquals(
            listOf("阿", "波", "刺"),
            names(BookShelfSorter.sort(items, BookShelfSort.NAME)),
        )
    }

    @Test
    fun `按作者档使用中文比较`() {
        val items = listOf(
            display("书一", author = "波波"),
            display("书二", author = "阿明"),
        )
        assertEquals(
            listOf("书二", "书一"),
            names(BookShelfSorter.sort(items, BookShelfSort.AUTHOR)),
        )
    }

    @Test
    fun `排序配置换算覆盖全部档位`() {
        listOf(true, false).forEach { ordered ->
            assertEquals(BookShelfSort.LATEST_CHAPTER_TIME, BookShelfSort.fromGroupSort(1, ordered))
            assertEquals(BookShelfSort.NAME, BookShelfSort.fromGroupSort(2, ordered))
            assertEquals(BookShelfSort.ORDER, BookShelfSort.fromGroupSort(3, ordered))
            assertEquals(BookShelfSort.COMPREHENSIVE, BookShelfSort.fromGroupSort(4, ordered))
            assertEquals(BookShelfSort.AUTHOR, BookShelfSort.fromGroupSort(5, ordered))
        }
    }

    @Test
    fun `未知排序配置按查询是否已排序落到不同档位`() {
        // 这是改造前两个书架列表页与书架管理页的既有差异，合并成单一实现时不能抹平：
        // flowShelfByGroup 在 SQL 里已按 durChapterTime DESC 排序 → 沿用原序；
        // flowByGroup 的多个子查询没有排序 → 必须显式按 durChapterTime 倒序
        listOf(0, -1, 99).forEach { unknown ->
            assertEquals(BookShelfSort.NONE, BookShelfSort.fromGroupSort(unknown, queryOrdered = true))
            assertEquals(BookShelfSort.DURATION_TIME, BookShelfSort.fromGroupSort(unknown, queryOrdered = false))
        }
    }

    @Test
    fun `管理页默认档按最近阅读时间倒序`() {
        // 这是改造中一度丢失的行为：flowByGroup 委托的子查询里 flowAudio / flowLocal /
        // flowVideo 没有 ORDER BY，所以管理页的默认档必须显式按 durChapterTime 倒序，
        // 不能像列表页那样「沿用原序」。此用例专门锁住这条路径。
        val books = listOf(
            book("甲", durChapterTime = 100L),
            book("乙", durChapterTime = 300L),
            book("丙", durChapterTime = 200L),
        )
        val sort = BookShelfSort.fromGroupSort(configuredSort = 0, queryOrdered = false)
        assertEquals(BookShelfSort.DURATION_TIME, sort)
        assertEquals(
            listOf("乙", "丙", "甲"),
            BookShelfSorter.sortBooks(books, sort).map { it.name },
        )
    }

    @Test
    fun `列表页默认档沿用查询顺序`() {
        // flowShelfByGroup 在 SQL 里已按 durChapterTime DESC 排序，所以默认档不重排
        val items = listOf(
            display("甲", durChapterTime = 100L),
            display("乙", durChapterTime = 300L),
        )
        val sort = BookShelfSort.fromGroupSort(configuredSort = 0, queryOrdered = true)
        assertEquals(BookShelfSort.NONE, sort)
        assertEquals(listOf("甲", "乙"), names(BookShelfSorter.sort(items, sort)))
    }

    @Test
    fun `Book 重载与投影版本排序结果一致`() {
        // 管理页用 Book、列表页用 BookShelfDisplay，两条路径的排序口径必须相同
        val books = listOf(
            book("甲", durChapterTime = 100L),
            book("乙", durChapterTime = 300L),
            book("丙", durChapterTime = 200L),
        )
        listOf(
            BookShelfSort.NONE,
            BookShelfSort.DURATION_TIME,
            BookShelfSort.LATEST_CHAPTER_TIME,
            BookShelfSort.ORDER,
            BookShelfSort.COMPREHENSIVE,
            BookShelfSort.NAME,
            BookShelfSort.AUTHOR,
        ).forEach { sort ->
            val displays = books.map { it.toDisplay() }
            assertEquals(
                "档位 $sort 下 Book 与 BookShelfDisplay 的排序结果不一致",
                names(BookShelfSorter.sort(displays, sort)),
                BookShelfSorter.sortBooks(books, sort).map { it.name },
            )
        }
    }

    /** 从 Book 构造投影，只用于「两个重载口径一致」这一条断言 */
    private fun io.legado.app.data.entities.Book.toDisplay() = display(
        name = name,
        author = author,
        latestChapterTime = latestChapterTime,
        durChapterTime = durChapterTime,
        order = order,
    )
}
