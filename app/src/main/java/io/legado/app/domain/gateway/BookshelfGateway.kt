package io.legado.app.domain.gateway

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.BookShelfItem
import io.legado.app.domain.model.BookShelfSort
import kotlinx.coroutines.flow.Flow

/**
 * 书架的数据契约。
 *
 * ## 读路径
 *
 * 列表一律以领域模型 [BookShelfItem] 表达。分组本身的观察与增删改见
 * [BookGroupGateway]：两者共用数据源，但变更理由不同（书籍列表变化 vs 分组增删改）。
 *
 * ## 写路径
 *
 * 分组改动走 [setGroup] / [addToGroup] / [removeFromGroup] 这组**定向写**，不再
 * 「改内存实体 → 整行 `update`」。后者有两个问题：一是会把实体里未加载的列一起覆盖
 * 回去，而管理页的列表来自 SQL 投影、本就不是完整实体；二是拖拽排序要为每本书回写
 * 全部 25 个字段，只为改一个 `order`。
 *
 * ## 仍引出实体的方法
 *
 * [loadBooks]、[deleteBooks]、[bookSourceOf] 带着实体（`data.entities.Book` /
 * `BookSource`），是对 `repository-rules.md` §3.1「Entity 不能出 `data/`」的
 * **已知例外**，登记在此：
 *
 * - **换源**（`BookshelfManageViewModel.changeSource`）依赖 `WebBook` 的搜索/取目录
 *   与 `Book.migrateTo`——后者是实体上的 Active Record 方法，要迁移得先把它从
 *   Entity 剥下来，属独立工作。
 * - **删除**要按书是否本地分别回调 `LocalBook.deleteBook` / `SourceCallBack`，
 *   两者都吃完整实体（用到 `coverUrl`、`bookUrl` 等若干非展示字段）。
 * - **清缓存**走 `BookHelp.clearCache(book)`，同样基于实体。
 *
 * [bookSourceOf] 是为删除链路取书源实体的配套方法（`SourceCallBack` 需要
 * `BookSource`）；它随删除链路一起退役。
 *
 * 这些方法的实体**只允许在上述链路上传递**，不得用于列表展示。等 `migrateTo`
 * 被淘汰、删除与清缓存改为只传 id 之后，它们应当一并去掉。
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
     * 按 bookUrl 集合取完整实体。
     *
     * **仅供换源、删除、清缓存三条链路使用**（见接口 KDoc 的例外说明），
     * 不要用于列表展示——展示一律走 [BookShelfItem]。
     */
    suspend fun loadBooks(bookUrls: List<String>): List<Book>

    /** 把一组书的分组位**替换**为 [groupId]（原有分组归属全部丢弃） */
    suspend fun setGroup(bookUrls: List<String>, groupId: Long)

    /** 把一组书**加入** [groupId]，保留原有分组归属（位或） */
    suspend fun addToGroup(bookUrls: List<String>, groupId: Long)

    /** 把一组书从 [groupId] **移出**，保留其他分组归属（位与反码） */
    suspend fun removeFromGroup(bookUrls: List<String>, groupId: Long)

    /**
     * 按顺序号落库（拖拽排序的收尾）。
     *
     * 入参是「bookUrl → order」的有序对，只写 `order` 一列。
     */
    suspend fun updateOrders(orders: List<Pair<String, Int>>)

    /**
     * 批量设置「可更新」状态。
     *
     * [canUpdate] 为 false 时同时清掉「更新失败」类型位——沿用既有语义：
     * 标记为不可更新的书不再算更新失败。
     */
    suspend fun setCanUpdate(bookUrls: List<String>, canUpdate: Boolean)

    /** 删除书籍行。本地文件与书源回调由调用方用 [loadBooks] 的实体另行处理 */
    suspend fun deleteBooks(bookUrls: List<String>)

    /** 取某个书源的实体，供删除链路回调书源事件使用 */
    suspend fun bookSourceOf(origin: String): BookSource?
}
