package io.legado.app.domain.model

import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 书架领域模型的展示派生行为测试。
 *
 * 这些行为原先定义在 `data.dao.BookShelfDisplay`（SQL 投影类型）上，随领域模型
 * 抽取搬到 [BookShelfItem]。它们参与了书架卡片的阅读进度、未读章数、封面与简介
 * 展示，但此前没有测试——因为投影类型依赖 Room 的 `@Query`，难以单独构造。
 * 搬进 `domain/model` 后可脱离 Android 环境验证。
 */
class BookShelfItemTest {

    private fun item(
        type: Int = 0,
        origin: String = "origin",
        totalChapterNum: Int = 100,
        durChapterIndex: Int = 0,
        durChapterPos: Int = 0,
        coverUrl: String? = null,
        customCoverUrl: String? = null,
        intro: String? = null,
        customIntro: String? = null,
        readConfig: Book.ReadConfig? = null,
    ) = BookShelfItem(
        bookUrl = "url://book",
        origin = origin,
        originName = "书源",
        name = "书名",
        author = "作者",
        kind = null,
        customTag = null,
        intro = intro,
        customIntro = customIntro,
        coverUrl = coverUrl,
        customCoverUrl = customCoverUrl,
        wordCount = null,
        type = type,
        group = 0L,
        latestChapterTitle = null,
        latestChapterTime = 0L,
        lastCheckCount = 0,
        totalChapterNum = totalChapterNum,
        durChapterTitle = null,
        durChapterIndex = durChapterIndex,
        durChapterPos = durChapterPos,
        durChapterTime = 0L,
        canUpdate = false,
        order = 0,
        readConfig = readConfig,
    )

    // ---------------- 阅读进度 ----------------

    @Test
    fun `从未打开的书没有阅读进度`() {
        assertNull(item(durChapterIndex = 0, durChapterPos = 0).readProgress())
    }

    @Test
    fun `单章书只要动过就算读完`() {
        // 单章书没有章内位置信息，任何进度都视为 1f
        assertEquals(1f, item(totalChapterNum = 1, durChapterIndex = 0, durChapterPos = 5).readProgress())
        assertEquals(1f, item(totalChapterNum = 1, durChapterIndex = 1, durChapterPos = 0).readProgress())
    }

    @Test
    fun `多章书按章节索引占比给出进度`() {
        // 总章 11：读到第 6 章（索引 5）→ 5 / 10 = 0.5
        assertEquals(0.5f, item(totalChapterNum = 11, durChapterIndex = 5).readProgress())
        // 章节位置不参与分母计算，只用来判断「是否读过」
        assertEquals(0.5f, item(totalChapterNum = 11, durChapterIndex = 5, durChapterPos = 999).readProgress())
    }

    @Test
    fun `进度被夹在 0 到 1 之间`() {
        // 索引超过总章数（数据异常）时不应超过 1
        assertEquals(1f, item(totalChapterNum = 3, durChapterIndex = 99).readProgress())
    }

    // ---------------- 未读章数 ----------------

    @Test
    fun `未读章数是总章数减去已读索引再减一`() {
        // 总章 10、读到索引 3 → 剩余第 5..10 章，共 6 章
        assertEquals(6, item(totalChapterNum = 10, durChapterIndex = 3).getUnreadChapterNum())
    }

    @Test
    fun `未读章数不为负`() {
        // 索引越界时不返回负数
        assertEquals(0, item(totalChapterNum = 5, durChapterIndex = 99).getUnreadChapterNum())
    }

    // ---------------- 阅读模拟 ----------------

    @Test
    fun `未开启阅读模拟时未读章数按真实总章数算`() {
        val config = Book.ReadConfig(readSimulating = false, startChapter = 0, dailyChapters = 0)
        assertEquals(9, item(totalChapterNum = 10, durChapterIndex = 0, readConfig = config).getUnreadChapterNum())
    }

    @Test
    fun `开启阅读模拟时按每日解锁章节数推算出可用章数`() {
        // 从今天开始、起始章 0、每日 3 章 → 今天解锁 3 章；
        // 总章 100，可用 3 章，读到索引 0 → 未读 = 3 - 0 - 1 = 2
        val config = Book.ReadConfig(
            readSimulating = true,
            startDate = LocalDate.now(),
            startChapter = 0,
            dailyChapters = 3,
        )
        assertEquals(2, item(totalChapterNum = 100, durChapterIndex = 0, readConfig = config).getUnreadChapterNum())
    }

    @Test
    fun `阅读模拟的可用章数不超过总章数`() {
        // 每日 1000 章、总章 5 → 可用章数夹到 5，未读 = 5 - 0 - 1 = 4
        val config = Book.ReadConfig(
            readSimulating = true,
            startDate = LocalDate.now(),
            startChapter = 0,
            dailyChapters = 1000,
        )
        assertEquals(4, item(totalChapterNum = 5, durChapterIndex = 0, readConfig = config).getUnreadChapterNum())
    }

    // ---------------- 封面与简介取显示值 ----------------

    @Test
    fun `自定义封面优先于书源封面`() {
        assertEquals("custom", item(coverUrl = "src", customCoverUrl = "custom").getDisplayCover())
        // 自定义为空或空串时回退到书源封面
        assertEquals("src", item(coverUrl = "src", customCoverUrl = null).getDisplayCover())
        assertEquals("src", item(coverUrl = "src", customCoverUrl = "").getDisplayCover())
    }

    @Test
    fun `自定义简介优先于书源简介`() {
        assertEquals("custom", item(intro = "src", customIntro = "custom").getDisplayIntro())
        assertEquals("src", item(intro = "src", customIntro = null).getDisplayIntro())
    }

    @Test
    fun `简介纯文本剥掉格式标记`() {
        // <usehtml> 走 HTML 转纯文本
        assertEquals("abc", item(intro = "<usehtml>abc").getDisplayIntroPlainText())
        // <md> 走 markdown 去格式
        assertEquals("abc", item(intro = "<md>**abc**").getDisplayIntroPlainText())
        // 无标记时原样返回（仅去首尾空白）
        assertEquals("abc", item(intro = "  abc  ").getDisplayIntroPlainText())
        // 没有简介时返回空串而不是 null
        assertEquals("", item(intro = null).getDisplayIntroPlainText())
    }

    @Test
    fun `简介纯文本保留段落缩进`() {
        // HtmlFormatter 把 <p>/<div> 等块级标签转成换行并补全角空格缩进，这是
        // 有意的：书架简介要保留原文的段落感。此用例把这个行为钉住，
        // 避免日后误以为是多余空白而「顺手」清理掉。
        val plain = item(intro = "<usehtml><p>第一段</p><p>第二段</p>").getDisplayIntroPlainText()
        assertTrue("段落之间应当有换行", plain.contains("\n"))
        assertTrue("段落应当有全角空格缩进", plain.contains("　　"))
        assertTrue("正文内容应当保留", plain.contains("第一段") && plain.contains("第二段"))
    }

    // ---------------- 类型判定 ----------------

    @Test
    fun `本地书籍判定兼容旧版 type 为 0 的数据`() {
        // 旧版记录 type 为 0，靠 origin 前缀判断
        assertEquals(true, item(type = 0, origin = BookType.localTag).isLocal)
        assertEquals(true, item(type = 0, origin = "${BookType.webDavTag}books/a.txt").isLocal)
        assertEquals(false, item(type = 0, origin = "https://example.com").isLocal)
        // 新版按 type 位的与运算判断
        assertEquals(true, item(type = BookType.local).isLocal)
        assertEquals(false, item(type = BookType.text).isLocal)
    }

    @Test
    fun `音频视频图片判定按类型位`() {
        assertEquals(true, item(type = BookType.audio).isAudio)
        assertEquals(false, item(type = BookType.text).isAudio)
        assertEquals(true, item(type = BookType.video).isVideo)
        assertEquals(true, item(type = BookType.image).isImage)
    }
}
