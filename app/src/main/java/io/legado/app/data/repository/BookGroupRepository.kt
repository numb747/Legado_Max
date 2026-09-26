package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.entities.BookGroup
import io.legado.app.domain.gateway.BookGroupGateway
import kotlinx.coroutines.flow.Flow

/**
 * 分组子域的数据实现。
 *
 * ## 为什么注入整个 `AppDatabase` 而不是只注入两个 DAO
 *
 * `repository-rules.md` §3.4 写的是「Repository 不手动拼事务」。这里是有意偏离：
 * 规范那条针对的是「多次写同一组表」，那种情况把 `@Transaction` 打在 DAO 方法上即可。
 * 而本类里 [createGroup] 与 [deleteGroup] 的事务边界横跨**两个 DAO**，且
 * [createGroup] 的事务体内含「读-算-写」序列（`getUnusedId()` → `maxOrder` →
 * `getByID` → `bookDao.removeGroup` → `insert`）——DAO 级 `@Transaction` 既跨不了
 * DAO，也包不住调用方拼出来的这几步，写在哪一层都只能由 Repository 持有事务。
 *
 * 另一个约束：DAO 的这几个方法是**同步**的（`BookGroupDao.maxOrder` / `getUnusedId()`
 * 均非 suspend），无法参与 Room 的 suspend 事务调度，只能靠 `withTransaction`
 * 从外层把整段同步调用圈进去。调用方 `BaseViewModel.execute` 的默认上下文是
 * `Dispatchers.IO`，所以阻塞风险由调用方兜住。
 *
 * `HomepageModulesRepository` 仍是纯 DAO 注入的范本；本类多出的 `db` 参数是
 * 「跨表写」这一场景的代价，新增 Repository 若没有跨表写需求不要照抄。
 */
class BookGroupRepository(
    private val db: AppDatabase,
    private val bookGroupDao: BookGroupDao,
    private val bookDao: BookDao,
) : BookGroupGateway {

    override fun observeAllGroups(): Flow<List<BookGroup>> = bookGroupDao.flowAll()

    override fun observeSelectableGroups(): Flow<List<BookGroup>> = bookGroupDao.flowSelect()

    override suspend fun allGroups(): List<BookGroup> = bookGroupDao.all

    override suspend fun groupById(groupId: Long): BookGroup? = bookGroupDao.getByID(groupId)

    override suspend fun groupByName(groupName: String): BookGroup? = bookGroupDao.getByName(groupName)

    override suspend fun userGroupMask(): Long = bookGroupDao.all
        .filter { it.groupId > 0 }
        .fold(0L) { acc, group -> acc or group.groupId }

    override suspend fun groupNamesOf(bookGroupMask: Long): String =
        bookGroupDao.getGroupNames(bookGroupMask).joinToString(",")

    override suspend fun canAddGroup(): Boolean = bookGroupDao.canAddGroup

    override suspend fun createGroup(
        groupName: String,
        bookSort: Int,
        enableRefresh: Boolean,
        onlyUpdateRead: Boolean,
        cover: String?,
    ) {
        db.withTransaction {
            val groupId = bookGroupDao.getUnusedId()
            val bookGroup = BookGroup(
                groupId = groupId,
                groupName = groupName,
                cover = cover,
                bookSort = bookSort,
                enableRefresh = enableRefresh,
                onlyUpdateRead = onlyUpdateRead,
                order = bookGroupDao.maxOrder.plus(1),
            )
            // 复用的 id 上可能还挂着旧分组的书：先清归属再插入，否则新分组会继承
            // 一批并不属于它的书。原实现把这两步分开且无事务，中间态对 UI 可见。
            bookGroupDao.getByID(groupId) ?: bookDao.removeGroup(groupId)
            bookGroupDao.insert(bookGroup)
        }
    }

    override suspend fun updateGroup(vararg groups: BookGroup) {
        bookGroupDao.update(*groups)
    }

    override suspend fun deleteGroup(group: BookGroup) {
        db.withTransaction {
            bookGroupDao.delete(group)
            // 书籍的 group 是位掩码，这里只摘掉被删分组那一位，其余分组归属保持
            bookDao.removeGroup(group.groupId)
        }
    }

    override suspend fun ensureDefaultGroupVisible() {
        bookGroupDao.enableGroup(BookGroup.IdAll)
    }
}
