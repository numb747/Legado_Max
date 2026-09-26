package io.legado.app.domain.model

/**
 * 标签管理场景下的一本书。
 *
 * 由 `data.dao.BookTagInfo`（SQL 投影）映射而来，字段一一对应。存在的意义是
 * **让 UI 层不必 import `data.dao`**（`repository-rules.md` §3.1）——标签管理页、
 * 两个书架列表页、书详页的标签选择框都在用这个类型，此前它们各自直接引用投影类型，
 * 把 `data.dao` 包散到了六个 UI 文件里。
 *
 * 字段是「标签 + 智能标签」两个场景的并集：
 *
 * - 标签读写只需 [bookUrl] 与 [customTag]。
 * - 分组过滤（按书类型、按 `group` 位掩码）需要 [type] 与 [group]。
 * - 智能标签判定见 [io.legado.app.help.book.SmartTag]，需要 [origin]、
 *   章节进度、更新失败计数等。
 *
 * 这是**投影**而非完整书籍：[BookShelfItem] 面向书架卡片展示，字段不同、
 * 用途不同，不要合并。转成可写实体的函数放在 UI 包
 * （见 `ui/main/bookshelf/BookTagItemMapping.kt`）。
 */
data class BookTagItem(
    val bookUrl: String,
    val name: String,
    val author: String,
    val customTag: String?,
    val type: Int,
    val group: Long,
    val origin: String,
    val totalChapterNum: Int,
    val durChapterIndex: Int,
    val durChapterPos: Int,
    val lastCheckCount: Int,
    val canUpdate: Boolean,
)
