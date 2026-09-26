package io.legado.app.data.repository

import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.dao.BookShelfDisplay
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.BookshelfGateway
import io.legado.app.domain.model.BookShelfItem
import io.legado.app.domain.model.BookShelfSort
import io.legado.app.domain.model.BookShelfSorter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 书架读路径的实现。
 *
 * 只用构造注入的 DAO，不碰 `appDb` 全局单例，也不读 `AppConfig`——排序方式由调用方
 * 换算成 [BookShelfSort] 传进来（见 `BookshelfGateway.observeShelfByGroup`）。
 *
 * 排序放在这里而不是让调用方排，是为了让三个调用点共用同一份口径；[BookShelfSorter]
 * 本身是纯函数，同样可测。
 */
class BookshelfRepository(
    private val db: AppDatabase,
    private val bookDao: BookDao,
    private val bookGroupDao: BookGroupDao,
    private val bookSourceDao: BookSourceDao,
) : BookshelfGateway {

    override fun observeShelfByGroup(
        groupId: Long,
        sort: BookShelfSort,
    ): Flow<List<BookShelfItem>> = bookDao.flowShelfByGroup(groupId).map { displays ->
        // 先映射到领域模型再排序：排序键定义在 BookShelfItem 上
        BookShelfSorter.sort(displays.map { it.toBookShelfItem() }, sort)
    }

    override suspend fun loadBooks(bookUrls: List<String>): List<Book> =
        bookUrls.chunked(BATCH_SIZE).flatMap { bookDao.getByUrls(it) }

    override suspend fun setGroup(bookUrls: List<String>, groupId: Long) {
        bookUrls.chunked(BATCH_SIZE).forEach { bookDao.setGroupByUrls(it, groupId) }
    }

    override suspend fun addToGroup(bookUrls: List<String>, groupId: Long) {
        bookUrls.chunked(BATCH_SIZE).forEach { bookDao.addGroupByUrls(it, groupId) }
    }

    override suspend fun removeFromGroup(bookUrls: List<String>, groupId: Long) {
        bookUrls.chunked(BATCH_SIZE).forEach { bookDao.removeGroupByUrls(it, groupId) }
    }

    override suspend fun updateOrders(orders: List<Pair<String, Int>>) {
        if (orders.isEmpty()) return
        // 事务在 DAO 层（@Transaction），Repository 不手动拼
        bookDao.updateOrders(orders)
    }

    override suspend fun setCanUpdate(bookUrls: List<String>, canUpdate: Boolean) {
        bookUrls.chunked(BATCH_SIZE).forEach { bookDao.setCanUpdateWithTypeClear(it, canUpdate) }
    }

    override suspend fun deleteBooks(bookUrls: List<String>) {
        bookUrls.chunked(BATCH_SIZE).forEach { bookDao.deleteByUrls(it) }
    }

    override suspend fun bookSourceOf(origin: String): BookSource? = bookSourceDao.getBookSource(origin)

    private companion object {
        /**
         * `IN (:bookUrls)` 的分批大小。
         *
         * 旧 SQLite（Android 10 及以下）的 SQLITE_MAX_VARIABLE_NUMBER 上限为 999，
         * 需留余量避免 `too many SQL variables`。改用这些按 url 集合的定向语句后
         * 才出现这个约束——改造前是 `delete(*books)` 之类的逐行语句，语句数多但没有
         * 单语句参数上限。取值与 `ReadRecordRepository.DELETE_BATCH_SIZE` 一致。
         */
        const val BATCH_SIZE = 500
    }

}

/**
 * 投影类型到领域模型的映射。
 *
 * 按 `repository-rules.md` §3.1 的做法，转换函数以私有扩展放在 Repository 内
 * （对齐 `HomepageModulesRepository` 的 `HomepageModule.toModuleItem()`）。
 * 字段一一对应；派生行为（阅读进度、未读章数等）在 [BookShelfItem] 上。
 */
private fun BookShelfDisplay.toBookShelfItem(): BookShelfItem = BookShelfItem(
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
