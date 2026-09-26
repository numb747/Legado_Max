package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.constant.BookType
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
        if (bookUrls.isEmpty()) emptyList() else bookDao.getByUrls(bookUrls)

    override suspend fun setGroup(bookUrls: List<String>, groupId: Long) {
        if (bookUrls.isNotEmpty()) bookDao.setGroupByUrls(bookUrls, groupId)
    }

    override suspend fun addToGroup(bookUrls: List<String>, groupId: Long) {
        if (bookUrls.isNotEmpty()) bookDao.addGroupByUrls(bookUrls, groupId)
    }

    override suspend fun removeFromGroup(bookUrls: List<String>, groupId: Long) {
        if (bookUrls.isNotEmpty()) bookDao.removeGroupByUrls(bookUrls, groupId)
    }

    override suspend fun updateOrders(orders: List<Pair<String, Int>>) {
        if (orders.isEmpty()) return
        db.withTransaction {
            orders.forEach { (bookUrl, order) -> bookDao.updateOrder(bookUrl, order) }
        }
    }

    override suspend fun setCanUpdate(bookUrls: List<String>, canUpdate: Boolean) {
        if (bookUrls.isEmpty()) return
        db.withTransaction {
            bookDao.setCanUpdateByUrls(bookUrls, canUpdate)
            if (!canUpdate) {
                // 标记为不可更新的书不再算「更新失败」，清掉该类型位
                bookDao.removeTypeByUrls(bookUrls, BookType.updateError)
            }
        }
    }

    override suspend fun deleteBooks(bookUrls: List<String>) {
        if (bookUrls.isNotEmpty()) bookDao.deleteByUrls(bookUrls)
    }

    override suspend fun bookSourceOf(origin: String): BookSource? = bookSourceDao.getBookSource(origin)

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
