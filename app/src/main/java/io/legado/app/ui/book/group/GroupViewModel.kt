package io.legado.app.ui.book.group

import android.app.Application
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.repository.BookGroupRepository
import io.legado.app.data.repository.BookshelfRepository
import io.legado.app.domain.gateway.BookGroupGateway
import io.legado.app.domain.gateway.BookshelfGateway
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.postEvent

class GroupViewModel(application: Application) : BaseViewModel(application) {
    /**
     * 书架读路径的数据入口。与 HomepageViewModel 的接线方式一致：没有铺 Hilt，
     * 所以在此按需构造并注入 DAO。
     */
    val bookshelfGateway: BookshelfGateway =
        BookshelfRepository(appDb.bookDao, appDb.bookGroupDao)

    /** 分组读写路径的数据入口 */
    val groupGateway: BookGroupGateway =
        BookGroupRepository(appDb, appDb.bookGroupDao, appDb.bookDao)

    /** 分组数是否还能新增（上限 64） */
    fun canAddGroup(onResult: (Boolean) -> Unit) {
        execute {
            groupGateway.canAddGroup()
        }.onSuccess {
            onResult(it)
        }
    }

    fun upGroup(vararg bookGroup: BookGroup, finally: (() -> Unit)? = null) {
        execute {
            groupGateway.updateGroup(*bookGroup)
        }.onFinally {
            finally?.invoke()
        }
    }

    fun addGroup(
        groupName: String,
        bookSort: Int,
        enableRefresh: Boolean,
        onlyUpdateRead: Boolean,
        cover: String?,
        finally: () -> Unit,
    ) {
        execute {
            groupGateway.createGroup(groupName, bookSort, enableRefresh, onlyUpdateRead, cover)
        }.onFinally {
            finally()
        }
    }

    fun delGroup(bookGroup: BookGroup, finally: () -> Unit) {
        execute {
            groupGateway.deleteGroup(bookGroup)
            // 一并清理该分组的标签配置：否则会留下"管理标签页删不掉、却仍在书籍详情页可选标签里
            // 出现"的孤儿标签（分组已不存在，管理页不会再列出它）
            val tagMap = AppConfig.bookshelfGroupTags.toMutableMap()
            if (tagMap.remove(bookGroup.groupId) != null) {
                AppConfig.bookshelfGroupTags = tagMap
            }
            val hiddenMap = AppConfig.bookshelfHiddenTags.toMutableMap()
            if (hiddenMap.remove(bookGroup.groupId) != null) {
                AppConfig.bookshelfHiddenTags = hiddenMap
            }
        }.onFinally {
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            finally()
        }
    }
}
