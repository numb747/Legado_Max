package io.legado.app.domain.gateway

import io.legado.app.domain.model.BookTagItem

/**
 * 书籍标签的数据契约。
 *
 * ## 标签的两层存储
 *
 * 标签存在两个地方，本接口同时管这两层，因为它们总是成对变化：
 *
 * 1. **每本书的 `book.customTag`** —— 逗号分隔的纯文本，这本书实际打了哪些标签。
 * 2. **每个分组的标签配置** —— `AppConfig` 的两个 Map（可见标签、隐藏标签），
 *    记录这个分组下有哪些标签、哪些被隐藏。分组配置里的标签**不要求**当前有书在命中，
 *    所以「书籍移除标签后分组配置里仍保留」是有意设计，不是脏数据。
 *
 * ## 为什么要有这个 gateway
 *
 * 改动前，这两个 Map 的写入散在 4 个 UI 类里，每处都是同一个模式：
 *
 * ```kotlin
 * val map = AppConfig.bookshelfGroupTags.toMutableMap()   // 读全量
 * map[groupId] = ...                                      // 改一项
 * AppConfig.bookshelfGroupTags = map                      // 写回全量
 * ```
 *
 * 这个「读-改-写回」在 `BookshelfTagManageViewModel` 里出现 8 次，且都在主线程上跑。
 * 收进 gateway 后调用方只说「给这个分组加这些标签」，不再自己拼 read-modify-write。
 *
 * 读路径（[configuredTags] / [hiddenTags] / [reusableTagsOf]）单独提供，是为了让
 * UI 不必 import `AppConfig` 的标签字段——而 `AppConfig` 的两个 Map 也没有 Flow
 * 变体，配置变更后靠 `EventBus.BOOKSHELF_REFRESH` 通知重读，这个既有机制不变。
 *
 * ## 与 [BookGroupGateway] 的边界
 *
 * 分组被删除时，`GroupViewModel.delGroup` 会依次调 [BookGroupGateway.deleteGroup]
 * 与 [dropGroupConfig]。两个 gateway 各管各的表/配置，调用方串起这次复合操作——
 * 没有把「删分组并清理标签」收成一个方法，是因为那会让 `BookGroupGateway`
 * 反向依赖标签子域，而两边的变更理由本来就不同。
 */
interface BookTagGateway {

    /**
     * 全部书籍的标签视图（投影：标签读写 + 分组过滤 + 智能标签判定所需的字段）。
     *
     * 返回领域模型 [BookTagItem] 而非 `data.dao.BookTagInfo`——后者是 SQL 投影类型，
     * 直接交给 UI 会把 `data.dao` 包散到六个界面文件里（`repository-rules.md` §3.1）。
     * 映射与 `BookshelfRepository` 对 `BookShelfDisplay` 的做法一致，放在 Repository 内。
     */
    suspend fun allTagItems(): List<BookTagItem>

    /** 某个分组配置的可见标签（按配置顺序） */
    suspend fun configuredTags(groupId: Long): List<String>

    /** 某个分组配置的隐藏标签 */
    suspend fun hiddenTags(groupId: Long): Set<String>

    /**
     * 当前全部配置里的可复用标签，已剔除孤儿分组项。
     *
     * @param validGroupIds 当前实际存在的分组 id——配置里指向已删分组的项会被丢弃
     */
    suspend fun reusableTagsOf(validGroupIds: Set<Long>): List<String>

    /** 给分组追加标签（合并去重，保持既有顺序） */
    suspend fun addTags(groupId: Long, tags: List<String>)

    /**
     * 把一批标签并进多个分组的配置。
     *
     * **只做一次读-改-写回**，且全部无变化时不写存储。与逐个调 [addTags] 的区别是
     * 写入次数：N 个分组逐个调会写 N 次 SharedPreferences，本方法最多 1 次、
     * 无变化则 0 次。
     *
     * 两种调用场景共用这一个方法——书详页「把书籍的标签注册进它所属的各分组」，
     * 与标签管理页「把遍历书籍时发现的新标签并回各分组」，要做的都是「把某些标签
     * 并进某些分组」，区别只在入参怎么来。不为此拆两个方法。
     *
     * @param mergeByGroup key = groupId，value = 要并进该分组的标签
     */
    suspend fun mergeIntoGroups(mergeByGroup: Map<Long, List<String>>)

    /**
     * 丢弃某分组的全部标签配置（可见 + 隐藏）。
     *
     * 随分组删除一起调用：分组没了，它的标签配置也失去意义。不清理的话会留下
     * 孤儿配置——管理页看不到（分组已不在列表）、永远删不掉，却仍出现在
     * 书籍详情页的可选标签里。
     *
     * 与 [pruneOrphanGroups] 的区别：那个是按当前分组列表批量自愈，
     * 这个是针对已知被删分组的定向清理。
     */
    suspend fun dropGroupConfig(groupId: Long)

    /**
     * 丢弃指向已不存在分组的标签配置，返回清理后的两份配置。
     *
     * 自愈历史数据：分组被删时若只删了 `book_groups` 行，配置里该分组的标签就成了
     * 孤儿项——管理页看不到（分组不在列表里）、永远删不掉，却仍出现在书籍详情页的
     * 可选标签中。读配置时统一过滤可自愈。
     *
     * **只在确有改动时才写回**（无孤儿项则连 SharedPreferences 都不碰），
     * 否则每次进管理页都会触发一次无谓的写。
     *
     * @param validGroupIds 当前实际存在的分组 id
     * @return 清理后的可见标签与隐藏标签配置
     */
    suspend fun pruneOrphanGroups(validGroupIds: Set<Long>): PrunedTagConfig

    /** 设置标签在某分组的可见性 */
    suspend fun setTagVisible(groupId: Long, tag: String, visible: Boolean)

    /** 覆盖某分组的可见标签顺序 */
    suspend fun reorderTags(groupId: Long, newOrder: List<String>)

    /**
     * 跨全部分组重命名标签。
     *
     * 必须跨分组生效：只改当前分组会让其他分组留下同名空标签，看起来像
     * 「重命名时新建了一个标签、旧的没删」。
     *
     * 同时改写所有书籍 `customTag` 里的旧标签（在同一个事务里），
     * 并同步隐藏标签配置。
     */
    suspend fun renameTag(oldTag: String, newTag: String)

    /**
     * 删除某标签：从指定书籍的 `customTag` 与某分组的配置里一并移除。
     *
     * [books] 由调用方给定而非全表扫描——管理页的「删除标签」作用域是**当前分组内的书**
     * （`group.books`），不是全库。与 [renameTag] 的全表语义不同：改名必须全局生效，
     * 只改当前分组会让其他分组留下同名残留。
     */
    suspend fun deleteTag(groupId: Long, tag: String, books: List<TagTarget>)

    /**
     * 给一批书籍批量打/取消某个标签，**单事务**。
     *
     * 入参用 [TagTarget] 而不是 `data.dao.BookTagInfo`：后者是 SQL 投影类型，
     * 让它出现在 gateway 签名里会把 `data.dao` 包泄漏给 UI 层
     * （`repository-rules.md` §3.1）。只取改写标签所需的两个字段即可。
     */
    suspend fun updateBooksTags(books: List<TagTarget>, tag: String, selected: Boolean)

    /**
     * 按勾选集合一次性应用标签：在 [selectedUrls] 里的书打上标签，其余取消。
     *
     * 存在的理由是**原子性**。若调用方分别调两次 [updateBooksTags]（一次加、一次减），
     * 会开两个事务，中途崩溃就留下写了一半的批次。[books] 一次划分、
     * 一次事务落库才是改造前的语义。
     */
    suspend fun applyTagSelection(books: List<TagTarget>, selectedUrls: Set<String>, tag: String)
}

/**
 * 一次标签改写的目标书。
 *
 * 只要 `bookUrl`（写回定位）与 `customTag`（当前标签串）两个字段——
 * 其余字段（书名、作者、类型…）与标签改写无关。
 */
data class TagTarget(
    val bookUrl: String,
    val customTag: String?,
)

/**
 * 清理孤儿分组后的标签配置。
 *
 * [pruneOrphanGroups][BookTagGateway.pruneOrphanGroups] 的返回值：已经写回存储的
 * 结果快照，调用方拿它继续后续处理，不必再读一次配置。
 */
data class PrunedTagConfig(
    val configuredTags: Map<Long, List<String>>,
    val hiddenTags: Map<Long, Set<String>>,
)
