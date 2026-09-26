package io.legado.app.data.repository

import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.dao.BookShelfDisplay
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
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
    private val bookDao: BookDao,
    private val bookGroupDao: BookGroupDao,
) : BookshelfGateway {

    override fun observeShelfByGroup(
        groupId: Long,
        sort: BookShelfSort,
    ): Flow<List<BookShelfItem>> = bookDao.flowShelfByGroup(groupId).map { displays ->
        // 先映射到领域模型再排序：排序键定义在 BookShelfItem 上
        BookShelfSorter.sort(displays.map { it.toBookShelfItem() }, sort)
    }

    override fun observeBooksByGroup(groupId: Long): Flow<List<Book>> = bookDao.flowByGroup(groupId)

    override fun observeAllGroups(): Flow<List<BookGroup>> = bookGroupDao.flowAll()

    override fun observeSelectableGroups(): Flow<List<BookGroup>> = bookGroupDao.flowSelect()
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
