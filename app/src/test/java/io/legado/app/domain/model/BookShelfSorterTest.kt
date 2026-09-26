package io.legado.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 书架排序口径的单元测试。
 *
 * 这段逻辑原先在三个 UI 类里各写一遍，三份的分支数还不一致（只有样式 1 的
 * `BooksFragment` 有「按作者」档）。收敛成纯函数后可以逐档断言。
 *
 * 三条取数路径（两个书架列表页、书架管理页）现在都走 `flowShelfByGroup` 系列，
 * 其子查询**全部**带 `ORDER BY durChapterTime DESC`，所以默认档一律是
 * [BookShelfSort.NONE]（沿用查询顺序）。
 */
class BookShelfSorterTest {

    private fun display(
        name: String,
        author: String = "作者",
        latestChapterTime: Long = 0L,
        durChapterTime: Long = 0L,
        order: Int = 0,
    ) = BookShelfItem(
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

    private fun names(items: List<BookShelfItem>) = items.map { it.name }

    @Test
    fun `默认档保持原序不动`() {
        // SQL 已按 durChapterTime DESC 排好，内存再排不但是浪费，还会让同毫秒的书顺序抖动
        val items = listOf(
            display("甲", durChapterTime = 100L),
            display("乙", durChapterTime = 300L),
            display("丙", durChapterTime = 200L),
        )
        assertEquals(listOf("甲", "乙", "丙"), names(BookShelfSorter.sort(items, BookShelfSort.NONE)))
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
        assertEquals(BookShelfSort.LATEST_CHAPTER_TIME, BookShelfSort.fromGroupSort(1))
        assertEquals(BookShelfSort.NAME, BookShelfSort.fromGroupSort(2))
        assertEquals(BookShelfSort.ORDER, BookShelfSort.fromGroupSort(3))
        assertEquals(BookShelfSort.COMPREHENSIVE, BookShelfSort.fromGroupSort(4))
        assertEquals(BookShelfSort.AUTHOR, BookShelfSort.fromGroupSort(5))
    }

    @Test
    fun `未知排序配置一律落到默认档`() {
        // 三条取数路径的查询都在 SQL 里排好序，所以 0 / 负数 / 越界值都沿用查询顺序。
        // 历史上管理页走 flowByGroup（SQL 未排序）时需要显式倒序，该路径已随
        // 管理页改用 flowShelfByGroup 而消失。
        listOf(0, -1, 99).forEach { unknown ->
            assertEquals(BookShelfSort.NONE, BookShelfSort.fromGroupSort(unknown))
        }
    }

    @Test
    fun `全局配置为默认档时沿用查询顺序`() {
        val items = listOf(
            display("甲", durChapterTime = 100L),
            display("乙", durChapterTime = 300L),
        )
        val sort = BookShelfSort.fromGroupSort(configuredSort = 0)
        assertEquals(BookShelfSort.NONE, sort)
        assertEquals(listOf("甲", "乙"), names(BookShelfSorter.sort(items, sort)))
    }
}
