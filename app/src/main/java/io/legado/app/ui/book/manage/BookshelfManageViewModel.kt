package io.legado.app.ui.book.manage

import android.app.Application
import androidx.lifecycle.MutableLiveData
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.repository.BookGroupRepository
import io.legado.app.data.repository.BookshelfRepository
import io.legado.app.domain.gateway.BookGroupGateway
import io.legado.app.domain.gateway.BookshelfGateway
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.removeType
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.model.SourceCallBack
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.postEvent
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.delay
import java.io.File

class BookshelfManageViewModel(application: Application) : BaseViewModel(application) {
    /**
     * 书架读路径的数据入口。与 HomepageViewModel 的接线方式一致：没有铺 Hilt，
     * 所以在此按需构造并注入 DAO。
     */
    val bookshelfGateway: BookshelfGateway =
        BookshelfRepository(appDb, appDb.bookDao, appDb.bookGroupDao, appDb.bookSourceDao)

    /** 分组子域的数据入口 */
    val groupGateway: BookGroupGateway =
        BookGroupRepository(appDb, appDb.bookGroupDao, appDb.bookDao)

    /** 按 id 取分组名，取不到时回退到 [fallback] */
    fun loadGroupName(groupId: Long, fallback: String, onResult: (String) -> Unit) {
        execute {
            groupGateway.groupById(groupId)?.groupName ?: fallback
        }.onSuccess {
            onResult(it)
        }
    }

    /** 按分组名找回 id；找不到返回 0（沿用既有口径） */
    fun loadGroupIdByName(groupName: String, onResult: (Long) -> Unit) {
        execute {
            groupGateway.groupByName(groupName)?.groupId ?: 0L
        }.onSuccess {
            onResult(it)
        }
    }

    var groupId: Long = -1L
    var groupName: String? = null
    val batchChangeSourceState = MutableLiveData<Boolean>()
    val batchChangeSourceProcessLiveData = MutableLiveData<String>()
    var batchChangeSourceCoroutine: Coroutine<Unit>? = null

    /** 批量设置「可更新」状态 */
    fun setCanUpdate(bookUrls: List<String>, canUpdate: Boolean) {
        execute {
            bookshelfGateway.setCanUpdate(bookUrls, canUpdate)
        }.onFinally {
            // 更新状态影响"不可更新"等智能标签的命中，写库完成后刷新书架标签栏
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        }
    }

    /** 拖拽排序结果落库 */
    fun updateOrders(orders: List<Pair<String, Int>>) {
        execute {
            bookshelfGateway.updateOrders(orders)
        }
    }

    // ---- 分组位运算走定向写，不再整行回写实体 ----

    fun setGroup(bookUrls: List<String>, groupId: Long) {
        execute {
            bookshelfGateway.setGroup(bookUrls, groupId)
        }.onFinally {
            // 改分组会同时改变原分组与新分组的标签命中数量，必须通知书架重算标签栏
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        }
    }

    fun addToGroup(bookUrls: List<String>, groupId: Long) {
        execute {
            bookshelfGateway.addToGroup(bookUrls, groupId)
        }.onFinally {
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        }
    }

    fun removeFromGroup(bookUrls: List<String>, groupId: Long) {
        execute {
            bookshelfGateway.removeFromGroup(bookUrls, groupId)
        }.onFinally {
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        }
    }

    /**
     * 删除书籍。
     *
     * 入参是 bookUrl 列表，实体由 gateway 在数据层取出后回传到本方法——
     * 这是 [BookshelfGateway] KDoc 里登记的例外：删除要按书是否本地分别回调
     * [LocalBook.deleteBook] / [SourceCallBack]，两者都吃完整实体。
     */
    fun deleteBook(bookUrls: List<String>, deleteOriginal: Boolean = false) {
        execute {
            val books = bookshelfGateway.loadBooks(bookUrls)
            bookshelfGateway.deleteBooks(bookUrls)
            books.forEach {
                if (it.isLocal) {
                    LocalBook.deleteBook(it, deleteOriginal)
                } else {
                    SourceCallBack.callBackBook(
                        SourceCallBack.DEL_BOOK_SHELF,
                        bookshelfGateway.bookSourceOf(it.origin),
                        it,
                    )
                }
            }
        }.onFinally {
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        }
    }

    fun saveAllUseBookSourceToFile(success: (file: File) -> Unit) {
        execute {
            val path = "${context.filesDir}/shareBookSource.json"
            FileUtils.delete(path)
            val file = FileUtils.createFileWithReplace(path)
            val sources = appDb.bookDao.getAllUseBookSource()
            file.outputStream().buffered().use {
                GSON.writeToOutputStream(it, sources)
            }
            file
        }.onSuccess {
            success.invoke(it)
        }.onError {
            context.toastOnUi(it.stackTraceStr)
        }
    }

    /**
     * 批量换源。
     *
     * 入参是 bookUrl 列表；实体在数据层取出——`WebBook.preciseSearchAwait` 与
     * `Book.migrateTo` 都需要完整实体，属 [BookshelfGateway] KDoc 登记的例外。
     */
    fun changeSource(bookUrls: List<String>, source: BookSource) {
        batchChangeSourceCoroutine?.cancel()
        batchChangeSourceCoroutine = execute {
            val books = bookshelfGateway.loadBooks(bookUrls)
            val changeSourceDelay = AppConfig.batchChangeSourceDelay * 1000L
            books.forEachIndexed { index, book ->
                batchChangeSourceProcessLiveData.postValue("${index + 1} / ${books.size}")
                if (book.isLocal) return@forEachIndexed
                if (book.origin == source.bookSourceUrl) return@forEachIndexed
                val newBook = WebBook.preciseSearchAwait(source, book.name, book.author)
                    .onFailure {
                        AppLog.put("搜索书籍出错\n${it.localizedMessage}", it, true)
                    }.getOrNull() ?: return@forEachIndexed
                kotlin.runCatching {
                    if (newBook.tocUrl.isEmpty()) {
                        WebBook.getBookInfoAwait(source, newBook)
                    }
                }.onFailure {
                    AppLog.put("获取书籍详情出错\n${it.localizedMessage}", it, true)
                    return@forEachIndexed
                }
                WebBook.getChapterListAwait(source, newBook)
                    .onFailure {
                        AppLog.put("获取目录出错\n${it.localizedMessage}", it, true)
                    }.getOrNull()?.let { toc ->
                        book.migrateTo(newBook, toc)
                        book.removeType(BookType.updateError)
                        appDb.bookDao.insert(newBook)
                        appDb.bookChapterDao.insert(*toc.toTypedArray())
                    }
                delay(changeSourceDelay)
            }
        }.onStart {
            batchChangeSourceState.postValue(true)
        }.onFinally {
            batchChangeSourceState.postValue(false)
        }
    }

    /** 清缓存。实体在数据层取出——[BookHelp.clearCache] 需要完整实体 */
    fun clearCache(bookUrls: List<String>) {
        execute {
            bookshelfGateway.loadBooks(bookUrls).forEach {
                BookHelp.clearCache(it)
            }
        }.onSuccess {
            context.toastOnUi(R.string.clear_cache_success)
        }
    }
}
