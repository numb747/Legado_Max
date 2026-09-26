package io.legado.app.domain.gateway

import io.legado.app.data.entities.BookGroup

/**
 * 书籍分组的数据契约。
 *
 * 与 [BookshelfGateway] 分开：那个管「书架里的书」，这个管「分组本身」。两者都
 * 围绕书架，但变更原因不同（书籍列表变化 vs 分组增删改），按单一职责拆开。
 *
 * ## 关于直接暴露 `BookGroup` 实体
 *
 * 本接口直接使用 `data.entities.BookGroup`，没有另造领域模型。原因是：
 *
 * 1. `BookGroup` 在 UI 层有 17 个使用点，其中 `GroupEditDialog` 经 Bundle 传
 *    `Parcelable`（`putParcelable("group", bookGroup?.copy())`），`CoverImageView.load(group)`
 *    直接吃实体，`AppConfig.getBookSortByGroupId` 依赖它的 `getRealBookSort`。
 * 2. 该实体只有 8 个字段，且 `getRealBookSort` 这类派生行为本质上就是「配置解析」，
 *    拆到领域模型后仍需在 UI 侧重建同样的语义。
 *
 * 这是**有意的取舍**，登记在此以免后来者以为是遗漏。书架列表侧已经用领域模型
 * `BookShelfItem`（那边投影类型有 25 个字段，收益显著）。
 */
interface BookGroupGateway {

    /** 观察全部分组（含隐藏的），按 order 升序 */
    fun observeAllGroups(): kotlinx.coroutines.flow.Flow<List<BookGroup>>

    /** 观察可用于下拉选择的分组 */
    fun observeSelectableGroups(): kotlinx.coroutines.flow.Flow<List<BookGroup>>

    /** 已存在的全部分组（一次性读取，用于位掩码过滤等非观察场景） */
    suspend fun allGroups(): List<BookGroup>

    /** 按 id 取分组，不存在返回 null */
    suspend fun groupById(groupId: Long): BookGroup?

    /** 按名称取分组，不存在返回 null（管理页的「切换分组」按名字找回 id） */
    suspend fun groupByName(groupName: String): BookGroup?

    /**
     * 全部用户分组（`groupId > 0`）的位掩码并集。
     *
     * 书籍的 `group` 字段是位掩码，「这本书是否属于任何用户分组」只能靠这个并集判断
     * （`book.group and mask == 0L`）。掩码怎么拼属于数据层的知识，UI 只消费结果——
     * 这段 fold 原先在书架列表页（两个样式）与标签管理页各写一遍。
     */
    suspend fun userGroupMask(): Long

    /**
     * 取一本书命中的用户分组名，逗号分隔。
     *
     * `books.group` 是位掩码，所以「命中了哪些分组」只能由数据层解析——
     * UI 拿到名字即可，不需要知道掩码怎么解。
     */
    suspend fun groupNamesOf(bookGroupMask: Long): String

    /** 分组是否还能新增（上限 64） */
    suspend fun canAddGroup(): Boolean

    /**
     * 新建分组。
     *
     * 分配未占用的 groupId 与 order，并在同一个事务里完成「占用检查 → 清理残留
     * 书籍归属 → 插入」——这三步原先散在 ViewModel 里且无事务，读-算-写之间存在
     * 竞态（并发建组可能拿到同一个 id）。
     */
    suspend fun createGroup(
        groupName: String,
        bookSort: Int,
        enableRefresh: Boolean,
        onlyUpdateRead: Boolean,
        cover: String?,
    )

    /** 更新分组（名称、排序、封面等） */
    suspend fun updateGroup(vararg groups: BookGroup)

    /**
     * 删除分组。
     *
     * 在同一个事务里删除分组并把书籍从这个分组移出（`book.group` 去掉该位），
     * 避免「分组已删但书籍仍指向它」的中间态。
     */
    suspend fun deleteGroup(group: BookGroup)

    /**
     * 确保默认分组（「全部」）可见。
     *
     * 对应原先书架页在「分组列表为空」时直写 `enableGroup(IdAll)` 的行为——
     * 那是从 UI 观察结果反向触发数据库写入，语义上属于数据层的自愈。
     */
    suspend fun ensureDefaultGroupVisible()
}
