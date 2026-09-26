package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.TypeConverters
import androidx.room.Update
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.isNotShelf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 轻量书架键数据类
 *
 * 仅包含书架匹配所需的三个字段，用于替代全量 [Book] 查询，
 * 减少 Room 查询的内存开销（从 20+ 字段降为 3 个 String）。
 */
data class ShelfKey(
    val name: String,
    val author: String,
    val bookUrl: String,
)

/**
 * 轻量书架展示数据类
 *
 * 仅包含书架 UI 展示所需的字段，排除 [Book] 中不在书架界面使用的字段
 * （tocUrl、charset、variable、syncTime、durVolumeIndex、chapterInVolumeIndex、
 * originOrder、lastCheckTime），减少 Room 查询的内存开销。
 *
 * SQL 层面已包含 `WHERE (type & notShelf) = 0` 过滤和 `ORDER BY` 排序，
 * 避免在内存中做过滤和排序。
 *
 * 纯投影类型，只有字段——展示相关的派生行为（阅读进度、未读章数、简介纯文本等）
 * 已搬到领域模型 `domain.model.BookShelfItem`，UI 层用那个。
 *
 * @see BookDao.flowShelfByGroup
 * @see io.legado.app.domain.model.BookShelfItem
 */
@TypeConverters(Book.Converters::class)
data class BookShelfDisplay(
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
)

/**
 * 书数据访问接口
 */
@Dao
interface BookDao {

    /**
     * 轻量书架键查询：只返回 name/author/bookUrl 三个字段，排除 notShelf 类型。
     *
     * 供 [io.legado.app.help.book.BookshelfMatcher] 使用，避免加载完整 [Book] 实体。
     */
    @Query(
        """SELECT name, author, bookUrl FROM books
        WHERE type & ${BookType.notShelf} = 0 ORDER BY durChapterTime DESC""",
    )
    fun flowShelfKeys(): Flow<List<ShelfKey>>

    fun flowByGroup(groupId: Long): Flow<List<Book>> = when (groupId) {
        BookGroup.IdRoot -> flowRoot()
        BookGroup.IdAll -> flowAll()
        BookGroup.IdLocal -> flowLocal()
        BookGroup.IdAudio -> flowAudio()
        BookGroup.IdNetNone -> flowNetNoGroup()
        BookGroup.IdLocalNone -> flowLocalNoGroup()
        BookGroup.IdVideo -> flowVideo()
        BookGroup.IdError -> flowUpdateError()
        else -> flowByUserGroup(groupId)
    }.map { list ->
        list.filterNot { it.isNotShelf }
    }

    /**
     * 轻量书架展示查询：只返回 [BookShelfDisplay] 所需字段，
     * SQL 层面直接过滤 notShelf 类型并按 durChapterTime DESC 排序，
     * 避免在内存中做全量加载 + 过滤 + 排序。
     *
     * 排序由调用方在内存中完成（因为部分排序方式如中文名排序无法用 SQL 表达），
     * 但由于排除了不必要的大字段，内存开销大幅降低。
     */
    fun flowShelfByGroup(groupId: Long): Flow<List<BookShelfDisplay>> = when (groupId) {
        BookGroup.IdRoot -> flowShelfRoot()
        BookGroup.IdAll -> flowShelfAll()
        BookGroup.IdLocal -> flowShelfLocal()
        BookGroup.IdAudio -> flowShelfAudio()
        BookGroup.IdNetNone -> flowShelfNetNoGroup()
        BookGroup.IdLocalNone -> flowShelfLocalNoGroup()
        BookGroup.IdVideo -> flowShelfVideo()
        BookGroup.IdError -> flowShelfUpdateError()
        else -> flowShelfByUserGroup(groupId)
    }

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfAll(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.text}) > 0
        AND (type & ${BookType.local}) = 0
        AND ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        AND (select show from book_groups where groupId = ${BookGroup.IdNetNone}) != 1
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfRoot(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.audio}) > 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfAudio(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.video}) > 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfVideo(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.local}) > 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfLocal(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.audio}) = 0
        AND (type & ${BookType.local}) = 0
        AND (type & ${BookType.video}) = 0
        AND ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfNetNoGroup(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.local}) > 0
        AND ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfLocalNoGroup(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (`group` & :group) > 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfByUserGroup(group: Long): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, kind, customTag, intro, customIntro,
        coverUrl, customCoverUrl, wordCount, type, `group`, latestChapterTitle, latestChapterTime,
        lastCheckCount, totalChapterNum, durChapterTitle, durChapterIndex, durChapterPos, durChapterTime,
        canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.updateError}) > 0
        ORDER BY durChapterTime DESC
        """,
    )
    fun flowShelfUpdateError(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        select * from books where type & ${BookType.text} > 0
        and type & ${BookType.local} = 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        and (select show from book_groups where groupId = ${BookGroup.IdNetNone}) != 1
        """,
    )
    fun flowRoot(): Flow<List<Book>>

    @Query("SELECT * FROM books order by durChapterTime desc")
    fun flowAll(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE type & ${BookType.audio} > 0")
    fun flowAudio(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE type & ${BookType.video} > 0")
    fun flowVideo(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE type & ${BookType.local} > 0")
    fun flowLocal(): Flow<List<Book>>

    @Query(
        """
        select * from books where type & ${BookType.audio} = 0 and type & ${BookType.local} = 0 and type & ${BookType.video} = 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        """,
    )
    fun flowNetNoGroup(): Flow<List<Book>>

    @Query(
        """
        select * from books where type & ${BookType.local} > 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        """,
    )
    fun flowLocalNoGroup(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE (`group` & :group) > 0")
    fun flowByUserGroup(group: Long): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE name like '%'||:key||'%' or author like '%'||:key||'%'")
    fun flowSearch(key: String): Flow<List<Book>>

    @Query("SELECT * FROM books where type & ${BookType.updateError} > 0 order by durChapterTime desc")
    fun flowUpdateError(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE (`group` & :group) > 0")
    fun getBooksByGroup(group: Long): List<Book>

    @Query("SELECT * FROM books WHERE `name` in (:names)")
    fun findByName(vararg names: String): List<Book>

    @Query("select * from books where originName = :fileName")
    fun getBookByFileName(fileName: String): Book?

    @Query("SELECT * FROM books WHERE bookUrl = :bookUrl")
    fun getBook(bookUrl: String): Book?

    @Query("SELECT * FROM books WHERE name = :name and author = :author")
    fun getBook(name: String, author: String): Book?

    @Query("SELECT * FROM books WHERE name = :name LIMIT 1")
    fun getBookByName(name: String): Book?

    @Query("SELECT * FROM books WHERE name = :name and author = :author")
    fun findByNameAndAuthor(name: String, author: String): Flow<Book?>

    @Query(
        """select distinct bs.* from books, book_sources bs
        where origin == bookSourceUrl and origin not like '${BookType.localTag}%'
        and origin not like '${BookType.webDavTag}%'""",
    )
    fun getAllUseBookSource(): List<BookSource>

    @Query("SELECT * FROM books WHERE name = :name and origin = :origin")
    fun getBookByOrigin(name: String, origin: String): Book?

    @Query("select exists(select 1 from books where origin = :origin)")
    fun hasBookByOrigin(origin: String): Boolean

    @Query("update books set origin = :newUrl where origin = :oldUrl")
    fun updateOrigin(oldUrl: String, newUrl: String): Int

    @get:Query("select count(bookUrl) from books where (SELECT sum(groupId) FROM book_groups)")
    val noGroupSize: Int

    @get:Query("SELECT * FROM books where type & ${BookType.local} = 0")
    val webBooks: List<Book>

    @get:Query("SELECT * FROM books where type & ${BookType.local} = 0 and canUpdate = 1")
    val hasUpdateBooks: List<Book>

    @get:Query("SELECT * FROM books")
    val all: List<Book>

    @Query("SELECT * FROM books where type & :type > 0 and type & ${BookType.local} = 0")
    fun getByTypeOnLine(type: Int): List<Book>

    @get:Query("SELECT * FROM books where type & ${BookType.text} > 0 ORDER BY durChapterTime DESC limit 1")
    val lastReadBook: Book?

    @get:Query("SELECT bookUrl FROM books")
    val allBookUrls: List<String>

    @get:Query(
        "SELECT bookUrl, name, author, customTag, type, `group`, origin, " +
            "totalChapterNum, durChapterIndex, durChapterPos, lastCheckCount, canUpdate FROM books",
    )
    val allTagInfos: List<BookTagInfo>

    @get:Query("SELECT COUNT(*) FROM books")
    val allBookCount: Int

    @get:Query("select min(`order`) from books")
    val minOrder: Int

    @get:Query("select max(`order`) from books")
    val maxOrder: Int

    @Query("select exists(select 1 from books where bookUrl = :bookUrl)")
    fun has(bookUrl: String): Boolean

    @Query("select exists(select 1 from books where name = :name and author = :author)")
    fun has(name: String, author: String): Boolean

    @Query(
        """select exists(select 1 from books where type & ${BookType.local} > 0
        and (originName = :fileName or (origin != '${BookType.localTag}' and origin like '%' || :fileName)))""",
    )
    fun hasFile(fileName: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg book: Book)

    @Update
    fun update(vararg book: Book)

    @Delete
    fun delete(vararg book: Book)

    @Query("delete from books")
    fun deleteAll()

    @Transaction
    fun replace(oldBook: Book, newBook: Book) {
        delete(oldBook)
        insert(newBook)
    }

    @Query("update books set durChapterPos = :pos where bookUrl = :bookUrl")
    fun upProgress(bookUrl: String, pos: Int)

    @Query("update books set customTag = :customTag where bookUrl = :bookUrl")
    fun updateCustomTag(bookUrl: String, customTag: String?)

    @Query("update books set `group` = :newGroupId where `group` = :oldGroupId")
    fun upGroup(oldGroupId: Long, newGroupId: Long)

    @Query("update books set `group` = `group` - :group where `group` & :group > 0")
    fun removeGroup(group: Long)

    @Query("delete from books where type & ${BookType.notShelf} > 0")
    fun deleteNotShelfBook()

    // ---- 按 bookUrl 集合的定向写。书架管理页的分组/顺序操作原先靠「改内存实体
    // ---- 再整行 update」，会覆盖实体里未加载的列；这些定向语句只碰目标列。

    @Query("update books set `group` = :groupId where bookUrl in (:bookUrls)")
    fun setGroupByUrls(bookUrls: List<String>, groupId: Long)

    @Query("update books set `group` = `group` | :groupId where bookUrl in (:bookUrls)")
    fun addGroupByUrls(bookUrls: List<String>, groupId: Long)

    @Query("update books set `group` = `group` - :groupId where bookUrl in (:bookUrls) and `group` & :groupId > 0")
    fun removeGroupByUrls(bookUrls: List<String>, groupId: Long)

    @Query("update books set `order` = :order where bookUrl = :bookUrl")
    fun updateOrder(bookUrl: String, order: Int)

    @Query("update books set canUpdate = :canUpdate where bookUrl in (:bookUrls)")
    fun setCanUpdateByUrls(bookUrls: List<String>, canUpdate: Boolean)

    @Query("update books set type = type - :type where bookUrl in (:bookUrls) and type & :type > 0")
    fun removeTypeByUrls(bookUrls: List<String>, type: Int)

    @Query("select * from books where bookUrl in (:bookUrls)")
    fun getByUrls(bookUrls: List<String>): List<Book>

    @Query("delete from books where bookUrl in (:bookUrls)")
    fun deleteByUrls(bookUrls: List<String>)

    /**
     * 批量落库顺序号。
     *
     * 一条 `@Update`/`CASE WHEN` 无法表达「每行不同值」，所以只能逐条更新；
     * 用 `@Transaction` 包住，N 条语句只做一次提交。
     */
    @Transaction
    fun updateOrders(orders: List<Pair<String, Int>>) {
        orders.forEach { (bookUrl, order) -> updateOrder(bookUrl, order) }
    }

    /**
     * 批量设置「可更新」状态。
     *
     * 标为不可更新时同时清掉「更新失败」类型位——沿用既有语义：
     * 标记为不可更新的书不再算更新失败。
     */
    @Transaction
    fun setCanUpdateWithTypeClear(bookUrls: List<String>, canUpdate: Boolean) {
        setCanUpdateByUrls(bookUrls, canUpdate)
        if (!canUpdate) {
            removeTypeByUrls(bookUrls, BookType.updateError)
        }
    }
}

/**
 * 轻量标签查询数据类，仅包含标签管理与智能标签判定所需字段。
 */
data class BookTagInfo(
    val bookUrl: String,
    val name: String,
    val author: String,
    val customTag: String?,
    val type: Int,
    val group: Long,
    val origin: String,
    val totalChapterNum: Int,
    val durChapterIndex: Int,
    val durChapterPos: Int,
    val lastCheckCount: Int,
    val canUpdate: Boolean,
)
