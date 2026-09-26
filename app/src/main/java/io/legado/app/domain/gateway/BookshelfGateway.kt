package io.legado.app.domain.gateway

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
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
 * ## 关于直接暴露 `BookGroup`
 *
 * [observeAllGroups] / [observeSelectableGroups] 返回 `data.entities.BookGroup` 实体，
 * 没有另造领域模型。这是**batch 1 的遗留**：`BookGroup` 在 UI 层有 17 个使用点
 * （含 `GroupEditDialog` 经 Bundle 传 `Parcelable`、`CoverImageView.load(group)`、
 * `AppConfig` 依赖它的 `getRealBookSort`），迁移面显著大于书架列表，已排入后续批次。
 * 书架列表侧（[observeShelfByGroup]）已改为返回领域模型 [BookShelfItem]。
 */
interface BookshelfGateway {

    /**
     * 观察某个分组下的书架列表。
     *
     * [sort] 由调用方按分组配置换算（见 `BookShelfSort.of`）——排序方式属于用户偏好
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

    /** 观察全部分组（含隐藏的），按 order 升序 */
    fun observeAllGroups(): Flow<List<BookGroup>>

    /** 观察可用于下拉选择的分组 */
    fun observeSelectableGroups(): Flow<List<BookGroup>>
}
