package io.legado.app.ui.main.bookshelf

import io.legado.app.data.entities.Book
import io.legado.app.domain.model.BookShelfItem

/**
 * 转换为最小化 [Book] 对象，用于书架点击打开阅读界面。
 *
 * 包含 `startActivityForBook` 所需的全部字段（type、origin、bookUrl），
 * 但省略了 tocUrl、charset 等阅读界面内部会自行加载的字段。
 *
 * 放在 UI 包而不是 `domain/model`：这个转换会引出 `Book` 实体，而 `domain` 层
 * 不应依赖 `data` 包（`repository-rules.md` §3.1）。调用点全部在书架 UI 内，
 * 且「打开阅读界面」这个既有 API 边界本身就要 `Book`。
 */
internal fun BookShelfItem.toMinimalBook(): Book = Book(
    bookUrl = bookUrl,
    origin = origin,
    originName = originName,
    name = name,
    author = author,
    kind = kind,
    customTag = customTag,
    intro = intro,
    customIntro = customIntro,
    coverUrl = coverUrl,
    customCoverUrl = customCoverUrl,
    wordCount = wordCount,
    type = type,
    group = group,
    latestChapterTitle = latestChapterTitle,
    latestChapterTime = latestChapterTime,
    lastCheckCount = lastCheckCount,
    totalChapterNum = totalChapterNum,
    durChapterTitle = durChapterTitle,
    durChapterIndex = durChapterIndex,
    durChapterPos = durChapterPos,
    durChapterTime = durChapterTime,
    canUpdate = canUpdate,
    order = order,
    readConfig = readConfig,
)
