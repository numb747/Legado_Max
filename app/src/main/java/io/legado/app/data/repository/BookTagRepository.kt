package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookTagInfo
import io.legado.app.domain.gateway.BookTagGateway
import io.legado.app.domain.model.BookTagItem
import io.legado.app.domain.gateway.PrunedTagConfig
import io.legado.app.domain.gateway.TagTarget
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.book.BookTagManagement
import io.legado.app.help.config.AppConfig
import java.util.Locale

/**
 * 标签子域的数据实现。
 *
 * ## 事务边界
 *
 * 标签写在两个介质上：`book.customTag`（Room）与 `AppConfig` 的两个 Map
 * （SharedPreferences）。**Room 事务管不到 SharedPreferences**，所以一次
 * 「书籍 + 配置」的复合写无法做到原子——本类保持了改造前既有的边界：
 *
 * - [renameTag] 原实现在 `withTransaction` 内改书籍、在事务外改配置。两者仍分开。
 * - [deleteTag] 同 [renameTag]。
 * - [updateBooksTags] 只改书籍，走事务；不碰配置。
 *
 * 也就是说，进程在两次写之间被杀，配置与书籍会暂时不一致。这是既有行为，
 * 本次迁移不改（改成一致需要把配置也纳入 Room，是 DB schema 变更，属独立工作）。
 *
 * ## 配置的读写
 *
 * `AppConfig` 的两个 setter 自带归一化（trim / 去重 / 丢空条目 / 空 Map 时删 key），
 * 所以这里只在需要时 `toMutableMap()` 改一项再整体写回——与改造前各调用点的写法一致，
 * 区别只是收敛到了一处。
 *
 * `repository-rules.md` §3.4 说「Repository 不手动拼事务」，本类与
 * [BookGroupRepository] 同样是有意偏离：事务体内是「读书籍 → 算出新 tag → 写回」的
 * 序列，且跨 Dao 与配置，DAO 级 `@Transaction` 包不住。
 */
class BookTagRepository(
    private val db: AppDatabase,
    private val bookDao: BookDao,
) : BookTagGateway {

    override suspend fun allTagItems(): List<BookTagItem> =
        bookDao.allTagInfos.map { it.toBookTagItem() }

    override suspend fun configuredTags(groupId: Long): List<String> =
        AppConfig.bookshelfGroupTags[groupId].orEmpty()

    override suspend fun hiddenTags(groupId: Long): Set<String> =
        AppConfig.bookshelfHiddenTags[groupId].orEmpty()

    override suspend fun reusableTagsOf(validGroupIds: Set<Long>): List<String> =
        BookTagManagement
            .pruneUnknownGroups(AppConfig.bookshelfGroupTags, validGroupIds)
            .values
            .flatten()

    override suspend fun addTags(groupId: Long, tags: List<String>) {
        mergeIntoGroups(mapOf(groupId to tags))
    }

    override suspend fun mergeIntoGroups(mergeByGroup: Map<Long, List<String>>) {
        if (mergeByGroup.isEmpty()) return
        val map = AppConfig.bookshelfGroupTags.toMutableMap()
        var changed = false
        mergeByGroup.forEach { (groupId, tags) ->
            val incoming = BookTagManagement.mergeTags(emptyList(), tags)
            if (incoming.isEmpty()) return@forEach
            val merged = BookTagManagement.mergeTags(map[groupId].orEmpty(), incoming)
            if (merged != map[groupId]) {
                map[groupId] = merged
                changed = true
            }
        }
        // 无变化则不写存储——改造前各调用点就是这个门控
        if (changed) {
            AppConfig.bookshelfGroupTags = map
        }
    }

    override suspend fun applyTagSelection(
        books: List<TagTarget>,
        selectedUrls: Set<String>,
        tag: String,
    ) {
        if (books.isEmpty()) return
        // 一次划分、一个事务：分别调两次 updateBooksTags 会开两个事务，
        // 中途崩溃会留下写了一半的批次
        db.withTransaction {
            books.forEach { book ->
                val write = BookTagManagement.updateTag(
                    customTag = book.customTag,
                    tag = tag,
                    selected = book.bookUrl in selectedUrls,
                ) ?: return@forEach
                bookDao.updateCustomTag(book.bookUrl, write.customTag)
            }
        }
    }

    override suspend fun dropGroupConfig(groupId: Long) {
        val tagMap = AppConfig.bookshelfGroupTags.toMutableMap()
        if (tagMap.remove(groupId) != null) {
            AppConfig.bookshelfGroupTags = tagMap
        }
        val hiddenMap = AppConfig.bookshelfHiddenTags.toMutableMap()
        if (hiddenMap.remove(groupId) != null) {
            AppConfig.bookshelfHiddenTags = hiddenMap
        }
    }

    override suspend fun pruneOrphanGroups(validGroupIds: Set<Long>): PrunedTagConfig {
        val storedTagMap = AppConfig.bookshelfGroupTags
        val configuredMap =
            BookTagManagement.pruneUnknownGroups(storedTagMap, validGroupIds).toMutableMap()
        var configuredChanged = configuredMap.size != storedTagMap.size

        val storedHiddenMap = AppConfig.bookshelfHiddenTags
        val hiddenMap = BookTagManagement.pruneUnknownGroups(storedHiddenMap, validGroupIds)
        var hiddenChanged = hiddenMap.size != storedHiddenMap.size

        return PrunedTagConfig(
            configuredTags = configuredMap,
            hiddenTags = hiddenMap,
        ).also {
            // 只在确有孤儿项时写回：无改动则连 SharedPreferences 都不碰
            if (configuredChanged) {
                AppConfig.bookshelfGroupTags = configuredMap
            }
            if (hiddenChanged) {
                AppConfig.bookshelfHiddenTags = hiddenMap
            }
        }
    }

    override suspend fun setTagVisible(groupId: Long, tag: String, visible: Boolean) {
        val map = AppConfig.bookshelfHiddenTags.toMutableMap()
        val tags = map[groupId].orEmpty().toMutableSet()
        tags.removeAll { it.equals(tag, ignoreCase = true) }
        if (!visible) tags.add(tag)
        if (tags.isEmpty()) map.remove(groupId) else map[groupId] = tags
        AppConfig.bookshelfHiddenTags = map
    }

    override suspend fun reorderTags(groupId: Long, newOrder: List<String>) {
        val map = AppConfig.bookshelfGroupTags.toMutableMap()
        // 保留 mergeTags 时从书籍中自动发现的、不在 newOrder 中的标签（追加到末尾）
        val remaining = map[groupId].orEmpty().filterNot { tag ->
            newOrder.any { it.equals(tag, ignoreCase = true) }
        }
        map[groupId] = newOrder + remaining
        AppConfig.bookshelfGroupTags = map
    }

    override suspend fun renameTag(oldTag: String, newTag: String) {
        db.withTransaction {
            replaceInBookTags(oldTag) { tags ->
                val index = tags.indexOfFirst { it.equals(oldTag, ignoreCase = true) }
                if (index < 0) {
                    null
                } else {
                    tags.toMutableList().apply { this[index] = newTag }
                        // 新名与已有标签冲突时去重，保证一本书里只留一个
                        .distinctBy { it.lowercase(Locale.ROOT) }
                }
            }
        }
        // 所有分组的标签配置与隐藏标签同样改名，避免别处残留同名旧标签
        AppConfig.bookshelfGroupTags = BookTagManagement.renameInGroups(
            AppConfig.bookshelfGroupTags,
            oldTag,
            newTag,
        )
        AppConfig.bookshelfHiddenTags = BookTagManagement.renameInHiddenGroups(
            AppConfig.bookshelfHiddenTags,
            oldTag,
            newTag,
        )
    }

    override suspend fun deleteTag(groupId: Long, tag: String, books: List<TagTarget>) {
        if (books.isNotEmpty()) {
            db.withTransaction {
                books.forEach { book ->
                    val write = BookTagManagement.updateTag(
                        customTag = book.customTag,
                        tag = tag,
                        selected = false,
                    ) ?: return@forEach
                    bookDao.updateCustomTag(book.bookUrl, write.customTag)
                }
            }
        }
        val hiddenMap = AppConfig.bookshelfHiddenTags.toMutableMap()
        hiddenMap[groupId] = hiddenMap[groupId].orEmpty()
            .filterNot { it.equals(tag, ignoreCase = true) }
            .toSet()
        if (hiddenMap[groupId].isNullOrEmpty()) hiddenMap.remove(groupId)
        AppConfig.bookshelfHiddenTags = hiddenMap
        val tagMap = AppConfig.bookshelfGroupTags.toMutableMap()
        tagMap[groupId] = tagMap[groupId].orEmpty()
            .filterNot { it.equals(tag, ignoreCase = true) }
        AppConfig.bookshelfGroupTags = tagMap
    }

    override suspend fun updateBooksTags(books: List<TagTarget>, tag: String, selected: Boolean) {
        if (books.isEmpty()) return
        db.withTransaction {
            books.forEach { book ->
                val write = BookTagManagement.updateTag(
                    customTag = book.customTag,
                    tag = tag,
                    selected = selected,
                ) ?: return@forEach
                bookDao.updateCustomTag(book.bookUrl, write.customTag)
            }
        }
    }

    /**
     * 遍历全表，对包含 [tag] 的书籍改写其标签列表。
     *
     * [transform] 返回 null 表示无需改动该书（原实现用 `?: return@forEach` 表达同一语义）。
     * 注意这里读的是 `allTagInfos` 投影——标签改写只需 bookUrl 与 customTag，
     * 不必拉取完整实体。
     */
    private fun BookTagInfo.toBookTagItem(): BookTagItem = BookTagItem(
        bookUrl = bookUrl,
        name = name,
        author = author,
        customTag = customTag,
        type = type,
        group = group,
        origin = origin,
        totalChapterNum = totalChapterNum,
        durChapterIndex = durChapterIndex,
        durChapterPos = durChapterPos,
        lastCheckCount = lastCheckCount,
        canUpdate = canUpdate,
    )

    private fun replaceInBookTags(
        tag: String,
        transform: (List<String>) -> List<String>?,
    ) {
        bookDao.allTagInfos.forEach { book ->
            if (!BookTagHelper.has(book.customTag, tag)) return@forEach
            val tags = BookTagHelper.parse(book.customTag)
            val updated = transform(tags) ?: return@forEach
            bookDao.updateCustomTag(book.bookUrl, BookTagHelper.join(updated))
        }
    }
}
