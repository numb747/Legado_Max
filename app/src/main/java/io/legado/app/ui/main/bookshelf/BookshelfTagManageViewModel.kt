package io.legado.app.ui.main.bookshelf

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.repository.BookGroupRepository
import io.legado.app.data.repository.BookTagRepository
import io.legado.app.domain.gateway.BookGroupGateway
import io.legado.app.domain.gateway.BookTagGateway
import io.legado.app.domain.gateway.TagTarget
import io.legado.app.domain.model.BookTagItem
import io.legado.app.data.entities.BookGroup
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.book.BookTagManagement
import io.legado.app.help.book.SmartTag
import io.legado.app.help.book.SmartTagConfig
import io.legado.app.help.book.toSmartTagSnapshot
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 书架标签管理 ViewModel。
 *
 * 使用裸 [viewModelScope.launch] 而非 [io.legado.app.help.coroutine.Coroutine]，
 * 因为本 ViewModel 不继承 [io.legado.app.base.BaseViewModel]，且变更操作需同步更新 UiState。
 */
class BookshelfTagManageViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private var focusGroupId: Long = BookGroup.IdAll

    /** 分组子域的数据入口。本类不继承 BaseViewModel，故直接持有 gateway 实例 */
    private val groupGateway: BookGroupGateway =
        BookGroupRepository(appDb, appDb.bookGroupDao, appDb.bookDao)

    /** 标签子域的数据入口 */
    private val tagGateway: BookTagGateway =
        BookTagRepository(appDb, appDb.bookDao)

    private val _uiState = MutableStateFlow(BookshelfTagManageUiState())
    val uiState: StateFlow<BookshelfTagManageUiState> = _uiState.asStateFlow()

    fun setFocusGroupId(groupId: Long) {
        focusGroupId = groupId
        loadTags()
    }

    /**
     * 加载所有分组及其标签数据。
     */
    fun loadTags() {
        _uiState.value = _uiState.value.copy(loading = true)
        viewModelScope.launch {
            val data = withContext(Dispatchers.IO) {
                val books = tagGateway.allTagItems()
                val groups = groupGateway.allGroups()
                    .filter { it.groupId != BookGroup.IdRoot }
                    .sortedBy { it.order }
                // 掩码统一从 gateway 取，避免与书架列表页的 fold 各写一份
                val userGroupMask = groupGateway.userGroupMask()
                // 分组删除后可能在配置里留下孤儿标签项：统一丢弃并写回，
                // 否则它们只在书籍详情页的可选标签里出现，管理页却无法删除
                val validGroupIds = groups.mapTo(HashSet()) { it.groupId }
                val pruned = tagGateway.pruneOrphanGroups(validGroupIds)
                val configuredMap = pruned.configuredTags.toMutableMap()
                val hiddenMap = pruned.hiddenTags
                // 遍历时从书籍中发现、配置里没有的标签，循环结束后交给 gateway 一次写回
                val discoveredTags = mutableMapOf<Long, List<String>>()
                val result = groups.mapNotNull { group ->
                    val groupBooks = booksInGroup(group, books, userGroupMask)
                    val existingTags = groupBooks
                        .flatMap { BookTagHelper.parse(it.customTag) }
                    val configuredTags = configuredMap[group.groupId].orEmpty()
                    val tags = BookTagManagement.mergeTags(configuredTags, existingTags)
                    if (configuredTags != tags) {
                        // 书籍里有、配置里没有的标签：记下来，循环后统一写回
                        discoveredTags[group.groupId] = tags
                    }
                    val hiddenTags = hiddenMap[group.groupId].orEmpty()
                    BookshelfTagGroupUi(
                        groupId = group.groupId,
                        groupName = group.groupName,
                        books = groupBooks,
                        tags = tags.map { tag ->
                            BookshelfTagItemUi(
                                name = tag,
                                assignedCount = groupBooks.count {
                                    BookTagHelper.has(it.customTag, tag)
                                },
                                visible = hiddenTags.none {
                                    it.equals(tag, ignoreCase = true)
                                },
                            )
                        },
                    )
                }
                // 把发现的新标签并回配置。走 gateway 而不是在这里拼
                // 「读全量 → 改 → 写回全量」——那正是本次要消除的模式
                if (discoveredTags.isNotEmpty()) {
                    tagGateway.mergeIntoGroups(discoveredTags)
                }
                // 智能标签：规则名/说明取决于语言，规则开关取自偏好；命中数量按全库书籍统计
                val context = getApplication<Application>()
                val resolvedRules = SmartTag.resolve(context)
                val snapshots = books.map { it.toSmartTagSnapshot() }
                val disabledRules = SmartTagConfig.disabledRuleIds(context)
                val smartItems = resolvedRules.map { rule ->
                    SmartTagItemUi(
                        id = rule.id,
                        name = rule.name,
                        description = rule.description,
                        assignedCount = snapshots.count { rule.match(it) },
                        enabled = rule.id !in disabledRules,
                    )
                }
                Triple(result, smartItems, SmartTagConfig.isEnabled(context))
            }
            _uiState.value = _uiState.value.copy(
                groups = data.first,
                smartTags = data.second,
                smartTagsEnabled = data.third,
                focusGroupId = focusGroupId,
                loading = false,
            )
        }
    }

    /**
     * 打开智能标签管理对话框。
     */
    fun showSmartTagDialog() {
        _uiState.value = _uiState.value.copy(dialog = BookshelfTagDialogState.SmartTags)
    }

    /**
     * 开关智能标签总开关。
     */
    fun setSmartTagsEnabled(enabled: Boolean) {
        SmartTagConfig.setEnabled(getApplication<Application>(), enabled)
        _uiState.value = _uiState.value.copy(smartTagsEnabled = enabled)
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    /**
     * 开关某个智能标签（子标签）。
     */
    fun setSmartTagEnabled(ruleId: String, enabled: Boolean) {
        SmartTagConfig.setRuleEnabled(getApplication<Application>(), ruleId, enabled)
        _uiState.value = _uiState.value.copy(
            smartTags = _uiState.value.smartTags.map {
                if (it.id == ruleId) it.copy(enabled = enabled) else it
            },
        )
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    /**
     * 打开添加标签对话框，让用户输入或选择标签。
     */
    fun showAddTagDialog(groupId: Long, groupName: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.AddTags(groupId, groupName),
        )
    }

    fun addTags(groupId: Long, tags: List<String>) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { tagGateway.addTags(groupId, tags) }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    fun setTagVisible(groupId: Long, tag: String, visible: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { tagGateway.setTagVisible(groupId, tag, visible) }
        }
        val groups = _uiState.value.groups.map { group ->
            if (group.groupId != groupId) {
                group
            } else {
                group.copy(
                    tags = group.tags.map { item ->
                        if (item.name.equals(tag, ignoreCase = true)) item.copy(visible = visible) else item
                    },
                )
            }
        }
        _uiState.value = _uiState.value.copy(groups = groups)
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    fun startManageBooks(group: BookshelfTagGroupUi, tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.ManageBooks(
                BookTagAssignmentUi(
                    groupId = group.groupId,
                    groupName = group.groupName,
                    tag = tag,
                    books = group.books,
                    initiallySelectedUrls = group.books.asSequence()
                        .filter { BookTagHelper.has(it.customTag, tag) }
                        .mapTo(linkedSetOf()) { it.bookUrl },
                ),
            ),
        )
    }

    fun confirmDeleteTag(group: BookshelfTagGroupUi, tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.DeleteConfirm(
                groupId = group.groupId,
                groupName = group.groupName,
                tag = tag,
                books = group.books,
            ),
        )
    }

    fun confirmRenameTag(tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.RenameTag(oldTag = tag),
        )
    }

    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(dialog = null)
    }

    fun saveAssignment(assignment: BookTagAssignmentUi, selectedUrls: Set<String>) {
        dismissDialog()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                // 一次划分、一个事务。不能分别调两次 updateBooksTags——
                // 那会开两个事务，中途崩溃留下写了一半的批次
                tagGateway.applyTagSelection(
                    books = assignment.books.map { TagTarget(it.bookUrl, it.customTag) },
                    selectedUrls = selectedUrls,
                    tag = assignment.tag,
                )
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    fun executeDeleteTag(groupId: Long, groupName: String, tag: String, books: List<BookTagItem>) {
        dismissDialog()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                tagGateway.deleteTag(groupId, tag, books.map { TagTarget(it.bookUrl, it.customTag) })
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    /**
     * 执行标签重命名。
     *
     * 标签以文本形式存在每本书的 customTag 中，所以改名必须**全局**生效：覆盖所有带旧标签的
     * 书籍（不限当前分组）以及所有分组的标签配置（含隐藏列表）。只改当前分组会让其他分组
     * 留下同名的空标签，观感就像"改名时新建了一个标签、旧标签没删掉"。
     */
    fun executeRenameTag(oldTag: String, newTag: String) {
        dismissDialog()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                tagGateway.renameTag(oldTag, newTag)
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    /**
     * 保存标签排序结果到配置。
     */
    fun reorderTags(groupId: Long, newOrder: List<String>) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { tagGateway.reorderTags(groupId, newOrder) }
        }
        // 乐观更新 UI 状态
        val groups = _uiState.value.groups.map { group ->
            if (group.groupId != groupId) {
                group
            } else {
                group.copy(
                    tags = newOrder.mapNotNull { tag ->
                        group.tags.firstOrNull { it.name.equals(tag, ignoreCase = true) }
                    } + group.tags.filterNot { item ->
                        newOrder.any { it.equals(item.name, ignoreCase = true) }
                    },
                )
            }
        }
        _uiState.value = _uiState.value.copy(groups = groups)
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    @Suppress("FunctionName")
    private fun booksInGroup(
        group: BookGroup,
        books: List<BookTagItem>,
        userGroupMask: Long,
    ): List<BookTagItem> = when (group.groupId) {
        BookGroup.IdAll -> books
        BookGroup.IdLocal -> books.filter { it.type and BookType.local > 0 }
        BookGroup.IdAudio -> books.filter { it.type and BookType.audio > 0 }
        BookGroup.IdVideo -> books.filter { it.type and BookType.video > 0 }
        BookGroup.IdError -> books.filter { it.type and BookType.updateError > 0 }
        BookGroup.IdNetNone -> books.filter {
            it.type and BookType.audio == 0 &&
                it.type and BookType.video == 0 &&
                it.type and BookType.local == 0 &&
                (it.group and userGroupMask) == 0L
        }
        BookGroup.IdLocalNone -> books.filter {
            it.type and BookType.audio == 0 &&
                it.type and BookType.video == 0 &&
                it.type and BookType.local > 0 &&
                (it.group and userGroupMask) == 0L
        }
        else -> if (group.groupId > 0) {
            books.filter { it.group and group.groupId > 0 }
        } else {
            emptyList()
        }
    }
}
