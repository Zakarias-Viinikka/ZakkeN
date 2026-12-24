package z.zndroid.db.reads

import uniffi.protocol.*
import z.zndroid.DbManager
import z.zndroid.db.schema.*

data class BlockMirrorRow(
    val blockId: String,
    val pageId: String,
    val content: String,
    val isTitle: Boolean,
    val fracPosition: String,
    val pageIsDisabled: Boolean,
    val meta: String
)

data class MenuPageRow(
    val pageId: String,
    val title: String,
    val isUntitled: Boolean
)

private fun <T> colOf(
    row: Row,
    columnsRead: List<String>,
    desc: ColumnDescriptor<T>
): T {
    val idx = columnsRead.indexOf(desc.name)
    if (idx < 0 || idx >= row.cols.size) {
        throw IllegalStateException("Column '${desc.name}' missing from row")
    }
    return desc.unwrap(row.cols[idx])
}

suspend fun getPageBlob(pageId: String): Result<ByteArray> {
    val columns = listOf(PagesTableSchema.blobbedPage.name)
    return DbManager.getData(GetDataIn(
        PagesTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.XEqualY(PagesTableSchema.pageId.name, pageId)),
        columns
    )).mapCatching { data ->
        val row = data.rows.firstOrNull() ?: throw Exception("Page not found: $pageId")
        colOf(row, columns, PagesTableSchema.blobbedPage)
    }
}

suspend fun isMainMenuPage(pageId: String): Boolean {
    val columns = listOf(PagesTableSchema.isMainMenuPage.name)
    return DbManager.getData(GetDataIn(
        PagesTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.XEqualY(PagesTableSchema.pageId.name, pageId)),
        columns
    )).mapCatching { data ->
        val row = data.rows.firstOrNull() ?: throw Exception("Page not found: $pageId")
        colOf(row, columns, PagesTableSchema.isMainMenuPage) == "true"
    }.getOrThrow()
}

suspend fun getPageIsDisabled(pageId: String): Result<Boolean> {
    val columns = listOf(PagesTableSchema.pageIsDisabled.name)
    return DbManager.getData(GetDataIn(
        PagesTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.XEqualY(PagesTableSchema.pageId.name, pageId)),
        columns
    )).mapCatching { data ->
        val row = data.rows.firstOrNull() ?: throw Exception("Page not found: $pageId")
        colOf(row, columns, PagesTableSchema.pageIsDisabled) == "true"
    }
}

suspend fun isPageDisabled(pageId: String): Boolean {
    val columns = listOf(EveryBlockInExistenceTableSchema.id.name)
    val out = DbManager.getData(GetDataIn(
        EveryBlockInExistenceTableSchema.TABLE_NAME,
        SelectArguments.Two(
            first = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name, pageId),
            join = JoinType.AND,
            second = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.pageIsDisabled.name, "true")
        ),
        columns
    )).getOrThrow()
    return out.rows.isNotEmpty()
}

suspend fun getBlocksForPageOrdered(pageId: String): Result<List<BlockMirrorRow>> {
    val columns = listOf(
        EveryBlockInExistenceTableSchema.myIdAsGivenByYrs.name,
        EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
        EveryBlockInExistenceTableSchema.content.name,
        EveryBlockInExistenceTableSchema.isTitle.name,
        EveryBlockInExistenceTableSchema.fracPosition.name,
        EveryBlockInExistenceTableSchema.pageIsDisabled.name,
        EveryBlockInExistenceTableSchema.meta.name
    )
    val orderBy = "${EveryBlockInExistenceTableSchema.fracPosition.name} ASC, ${EveryBlockInExistenceTableSchema.myIdAsGivenByYrs.name} ASC"
    return DbManager.getDataOrdered(GetDataOrderedIn(
        EveryBlockInExistenceTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name, pageId)),
        columns,
        orderBy
    )).mapCatching { data ->
        data.rows.map { row ->
            BlockMirrorRow(
                blockId = colOf(row, columns, EveryBlockInExistenceTableSchema.myIdAsGivenByYrs),
                pageId = colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo),
                content = colOf(row, columns, EveryBlockInExistenceTableSchema.content),
                isTitle = colOf(row, columns, EveryBlockInExistenceTableSchema.isTitle) == "true",
                fracPosition = colOf(row, columns, EveryBlockInExistenceTableSchema.fracPosition),
                pageIsDisabled = colOf(row, columns, EveryBlockInExistenceTableSchema.pageIsDisabled) == "true",
                meta = colOf(row, columns, EveryBlockInExistenceTableSchema.meta)
            )
        }
    }
}

data class DisabledPageRow(
    val pageId: String,
    val title: String,
    val isMainMenuPage: Boolean
)

/**
 * Every disabled page, as one row per page: its title row is the row that gets
 * read, and `is_part_of_main_menu_page` says which box it belongs in. The
 * opposite filter to [getMenuPages], which asks for `page_is_disabled = "false"`.
 */
suspend fun getDisabledPages(): Result<List<DisabledPageRow>> {
    val columns = listOf(
        EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
        EveryBlockInExistenceTableSchema.content.name,
        EveryBlockInExistenceTableSchema.isPartOfMainMenuPage.name
    )
    return DbManager.getData(GetDataIn(
        EveryBlockInExistenceTableSchema.TABLE_NAME,
        SelectArguments.Two(
            first = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.isTitle.name, "true"),
            join = JoinType.AND,
            second = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.pageIsDisabled.name, "true")
        ),
        columns
    )).mapCatching { data ->
        data.rows.map { row ->
            DisabledPageRow(
                pageId = colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo),
                title = colOf(row, columns, EveryBlockInExistenceTableSchema.content),
                isMainMenuPage = colOf(
                    row, columns, EveryBlockInExistenceTableSchema.isPartOfMainMenuPage
                ) == "true"
            )
        }
    }
}

suspend fun getMenuPages(): Result<List<MenuPageRow>> {
    val columns = listOf(
        EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
        EveryBlockInExistenceTableSchema.content.name
    )
    return DbManager.getData(GetDataIn(
        EveryBlockInExistenceTableSchema.TABLE_NAME,
        SelectArguments.Three(
            first = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.isTitle.name, "true"),
            join = JoinType.AND,
            second = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.isPartOfMainMenuPage.name, "true"),
            join2 = JoinType.AND,
            third = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.pageIsDisabled.name, "false")
        ),
        columns
    )).mapCatching { data ->
        data.rows.map { row ->
            val rawTitle = colOf(row, columns, EveryBlockInExistenceTableSchema.content)
            val isUntitled = rawTitle.isBlank()
            MenuPageRow(
                pageId = colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo),
                title = if (isUntitled) "Untitled" else rawTitle,
                isUntitled = isUntitled
            )
        }
    }
}

/**
 * Page-title search mirroring web's search_page_titles in search.rs:
 * - If query is empty or any whitespace-separated word is < 3 characters,
 *   falls back to in-memory substring filtering.
 * - Otherwise queries SQLite FTS5 (fts5_every_block_in_existence via db_wrapper.searchFts5)
 *   and filters matching row IDs by is_title = "true" AND page_is_disabled = "false".
 */
suspend fun searchPageTitles(query: String): Result<List<z.zndroid.MainPages.special_menu.TitleMatch>> {
    val trimmed = query.trim()
    val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val columns = listOf(
        EveryBlockInExistenceTableSchema.content.name,
        EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
    )

    suspend fun fallbackSearch(): Result<List<z.zndroid.MainPages.special_menu.TitleMatch>> {
        val args = SelectArguments.Two(
            first = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.isTitle.name, "true"),
            join = JoinType.AND,
            second = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.pageIsDisabled.name, "false"),
        )
        val lowercaseWords = words.map { it.lowercase() }
        return DbManager.getData(GetDataIn(
            EveryBlockInExistenceTableSchema.TABLE_NAME,
            args,
            columns,
        )).mapCatching { data ->
            data.rows.mapNotNull { row ->
                val title = colOf(row, columns, EveryBlockInExistenceTableSchema.content)
                val pageId = colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo)
                val lowerTitle = title.lowercase()
                if (lowercaseWords.all { lowerTitle.contains(it) }) {
                    z.zndroid.MainPages.special_menu.TitleMatch(title, pageId)
                } else null
            }
        }
    }

    if (trimmed.isEmpty() || words.any { it.length < 3 }) {
        return fallbackSearch()
    }

    val searchResult = DbManager.searchFts5(SearchFts5In(
        tableName = EveryBlockInExistenceTableSchema.TABLE_NAME,
        textToLookup = trimmed,
    ))

    val searchOut = searchResult.getOrElse {
        return fallbackSearch()
    }

    val matchingIds = searchOut.rows.mapNotNull { row ->
        when (val firstCol = row.cols.firstOrNull()) {
            is Col.Integer -> firstCol.v1.toString()
            is Col.Text -> firstCol.v1
            else -> null
        }
    }

    if (matchingIds.isEmpty()) {
        return Result.success(emptyList())
    }

    val args = SelectArguments.Three(
        first = SelectArgument.XInY(EveryBlockInExistenceTableSchema.id.name, matchingIds),
        join = JoinType.AND,
        second = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.isTitle.name, "true"),
        join2 = JoinType.AND,
        third = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.pageIsDisabled.name, "false"),
    )

    return DbManager.getData(GetDataIn(
        EveryBlockInExistenceTableSchema.TABLE_NAME,
        args,
        columns,
    )).mapCatching { data ->
        data.rows.map { row ->
            val title = colOf(row, columns, EveryBlockInExistenceTableSchema.content)
            val pageId = colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo)
            z.zndroid.MainPages.special_menu.TitleMatch(title, pageId)
        }
    }
}

data class BlockSearchHit(
    val pageId: String,
    val content: String
)

/**
 * Blocks (not just titles) whose content matches the query. Mirror of web's
 * search_blocks in search.rs: disabled pages are left out, and the same fts5
 * trigram rule applies (terms shorter than 3 chars fall back to substring
 * matching over every block).
 */
suspend fun searchBlocks(query: String): Result<List<BlockSearchHit>> {
    val trimmed = query.trim()
    val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (trimmed.isEmpty()) return Result.success(emptyList())

    val columns = listOf(
        EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
        EveryBlockInExistenceTableSchema.content.name,
    )

    fun matches(content: String): Boolean {
        val lowerContent = content.lowercase()
        return words.all { lowerContent.contains(it.lowercase()) }
    }

    suspend fun fallback(): Result<List<BlockSearchHit>> {
        return DbManager.getData(GetDataIn(
            EveryBlockInExistenceTableSchema.TABLE_NAME,
            SelectArguments.Single(SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.pageIsDisabled.name, "false")),
            columns,
        )).mapCatching { data ->
            data.rows.mapNotNull { row ->
                val content = colOf(row, columns, EveryBlockInExistenceTableSchema.content)
                if (matches(content)) {
                    BlockSearchHit(
                        pageId = colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo),
                        content = content,
                    )
                } else null
            }
        }
    }

    if (words.any { it.length < 3 }) {
        return fallback()
    }

    val searchOut = DbManager.searchFts5(SearchFts5In(
        tableName = EveryBlockInExistenceTableSchema.TABLE_NAME,
        textToLookup = trimmed,
    )).getOrElse { return fallback() }

    val matchingIds = searchOut.rows.mapNotNull { row ->
        when (val firstCol = row.cols.firstOrNull()) {
            is Col.Integer -> firstCol.v1.toString()
            is Col.Text -> firstCol.v1
            else -> null
        }
    }
    if (matchingIds.isEmpty()) return Result.success(emptyList())

    return DbManager.getData(GetDataIn(
        EveryBlockInExistenceTableSchema.TABLE_NAME,
        SelectArguments.Two(
            first = SelectArgument.XInY(EveryBlockInExistenceTableSchema.id.name, matchingIds),
            join = JoinType.AND,
            second = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.pageIsDisabled.name, "false"),
        ),
        columns,
    )).mapCatching { data ->
        data.rows.map { row ->
            BlockSearchHit(
                pageId = colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo),
                content = colOf(row, columns, EveryBlockInExistenceTableSchema.content),
            )
        }
    }
}

/** Every page's id, enabled or disabled. Mirror of web's get_all_page_ids. */
suspend fun getAllPageIds(): Result<List<String>> {
    val columns = listOf(PagesTableSchema.pageId.name)
    return DbManager.getData(GetDataIn(
        PagesTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.All),
        columns,
    )).mapCatching { data ->
        data.rows.map { row -> colOf(row, columns, PagesTableSchema.pageId) }
    }
}

/**
 * Every enabled page's (page_id, vec_embed). Pages whose vec_embed is empty
 * and disabled pages are left out. Mirror of web's get_all_page_vec_embeds.
 */
suspend fun getAllPageVecEmbeds(): Result<List<Pair<String, ByteArray>>> {
    val columns = listOf(
        PagesTableSchema.pageId.name,
        PagesTableSchema.vecEmbed.name,
        PagesTableSchema.pageIsDisabled.name,
    )
    return DbManager.getData(GetDataIn(
        PagesTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.All),
        columns,
    )).mapCatching { data ->
        data.rows.mapNotNull { row ->
            val pageId = colOf(row, columns, PagesTableSchema.pageId)
            val vecEmbed = colOf(row, columns, PagesTableSchema.vecEmbed)
            val pageStatus = colOf(row, columns, PagesTableSchema.pageIsDisabled)
            if (vecEmbed.isEmpty() || pageStatus == "true") null else (pageId to vecEmbed)
        }
    }
}

/**
 * page id -> title for just the given page ids. Used to label `[[PageNav|id]]`
 * links. Mirror of web's get_titles_for_page_ids in search.rs. Disabled pages
 * are included on purpose, so a link to one still shows its title.
 */
suspend fun getTitlesForPageIds(pageIds: List<String>): Result<Map<String, String>> {
    if (pageIds.isEmpty()) return Result.success(emptyMap())
    val columns = listOf(
        EveryBlockInExistenceTableSchema.content.name,
        EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
    )
    return DbManager.getData(GetDataIn(
        EveryBlockInExistenceTableSchema.TABLE_NAME,
        SelectArguments.Two(
            first = SelectArgument.XInY(EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name, pageIds),
            join = JoinType.AND,
            second = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.isTitle.name, "true"),
        ),
        columns
    )).mapCatching { data ->
        data.rows.associate { row ->
            colOf(row, columns, EveryBlockInExistenceTableSchema.idOfPageIBelongTo) to
                colOf(row, columns, EveryBlockInExistenceTableSchema.content)
        }
    }
}
