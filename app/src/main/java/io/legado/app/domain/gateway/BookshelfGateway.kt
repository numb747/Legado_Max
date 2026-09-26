package io.legado.app.domain.gateway

import io.legado.app.data.dao.BookShelfDisplay
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.domain.model.BookShelfSort
import kotlinx.coroutines.flow.Flow

/**
 * 书架的数据契约。
 *
 * 本接口目前只覆盖**读**路径（列表与分组观察）。写路径（添加/删除书籍、分组增删改、
 * 标签写入）尚未收敛，仍由各 ViewModel 直连 DAO；按 `repository-rules.md` 的
 * 「谁动谁改」，等对应功能被改动时再逐个迁进来，不做大爆炸重构。
 *
 * ## 关于直接暴露 `BookShelfDisplay` / `BookGroup` 这两个 data 层类型
 *
 * [observeShelfByGroup] 返回 `data.dao.BookShelfDisplay`，[observeAllGroups] 返回
 * `data.entities.BookGroup`，都没有另造领域模型。这是**有意的取舍**，理由是：
 *
 * 1. `BookShelfDisplay` 是 SQL 投影类型（25 个字段，按书架展示裁剪过），风格 1 的
 *    `DiffRecyclerAdapter<BookShelfDisplay>` 直接依赖它做 DiffUtil，字段级的相等语义
 *    是列表动画正确性的前提；换成领域模型会连带改掉 Diff 逻辑。
 * 2. 风格 2 需要的是 `Book`（`startActivityForBook`），走既有的
 *    `BookShelfDisplay.toMinimalBook()`（两者字段一一对应，纯搬运）。
 * 3. 另造一个 25 字段同形模型，只换来「UI 不 import data 包」这一条形式上的整洁，
 *    代价是每次读取多一次转换。
 *
 * 这与 `HomepageModulesRepository` 的做法不同——那里的实体带大量 UI 无关字段且存在
 * 多对多关联，值得隔离；书架这条投影查询没有这个问题。
 *
 * 同理 [observeAllGroups] 直接暴露 `BookGroup`：该实体只有 8 个字段，且 UI 依赖
 * 它的 `getRealBookSort` 派生行为与 `Parcelable` 语义。
 */
interface BookshelfGateway {

    /**
     * 观察某个分组下的书架列表。
     *
     * [sort] 由调用方按分组配置换算（见 `BookShelfSort.of`）——排序方式属于用户偏好
     * （存在 `AppConfig`），数据层不读偏好。
     */
    fun observeShelfByGroup(groupId: Long, sort: BookShelfSort): Flow<List<BookShelfDisplay>>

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
