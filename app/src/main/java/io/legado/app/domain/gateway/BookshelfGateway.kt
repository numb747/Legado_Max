package io.legado.app.domain.gateway

import io.legado.app.data.entities.Book
import io.legado.app.domain.model.BookShelfItem
import io.legado.app.domain.model.BookShelfSort
import kotlinx.coroutines.flow.Flow

/**
 * 书架的数据契约。
 *
 * 本接口目前只覆盖**读**路径（列表与分组观察）。写路径（添加/删除书籍、分组增删改、
 * 标签写入）尚未收敛，仍由各 ViewModel 直连 DAO；按 `repository-rules.md` 的
 * 「谁动谁改」，等对应功能被改动时再逐个迁进来，不做大爆炸重构。
 *
 * 分组本身的观察与增删改不在本接口，见 [BookGroupGateway]。原先
 * `observeAllGroups` / `observeSelectableGroups` 在两个 gateway 上各有一份逐字
 * 相同的委托实现，那属于「一个数据源、两个出口」，已合并到 [BookGroupGateway]：
 * 分组读写的变更理由与「书架里的书」不同，不该因为调用方懒得分一个 gateway 就重复。
 *
 * ## 关于 [observeBooksByGroup] 返回 `Book`
 *
 * 这是本接口唯一引出实体（`data.entities.Book`）的方法，与 `repository-rules.md`
 * §3.1「Entity 不能出 `data/`」冲突，属于**已知待办**：书架管理页需要可编辑的完整
 * 实体来做多选改分组/换源，收敛它要连带把写路径（`appDb.bookDao.update` 等）一起
 * 迁进 gateway，是独立一批的工作量。在写路径收敛前，这里保持实体返回是刻意选择——
 * 现在补一个领域模型只会让「读出来的模型」和「写回去的实体」并行两套。
 */
interface BookshelfGateway {

    /**
     * 观察某个分组下的书架列表。
     *
     * [sort] 由调用方按分组配置换算（见 `BookShelfSort.fromGroupSort`）——排序方式属于用户偏好
     * （存在 `AppConfig`），数据层不读偏好。
     */
    fun observeShelfByGroup(groupId: Long, sort: BookShelfSort): Flow<List<BookShelfItem>>

    /**
     * 观察某个分组下的书籍，不过滤「不在书架」的书籍。
     *
     * 书架管理页（多选删除、改分组、换源）需要包含 notShelf 的完整列表，
     * 与只读书架列表的 [observeShelfByGroup] 用途不同，所以是两个方法。
     */
    fun observeBooksByGroup(groupId: Long): Flow<List<Book>>

}
