package z.zndroid.executor

import rustlib.client_table_blueprints.*
import uniffi.protocol.*
import z.zndroid.DbManager
import z.zndroid.db.reads.getPageIsDisabled
import z.zndroid.db.schema.ClientLoveLetterTableSchema
import z.zndroid.db.schema.EveryBlockInExistenceTableSchema
import z.zndroid.db.schema.PagesTableSchema

internal suspend fun setColumnWhere(
    table: String,
    keyCol: String,
    keyValue: String,
    column: String,
    newValue: Col
) {
    DbManager.editColInRowWhere(EditColInRowWhereIn(
        tableName = table,
        whereClause = SelectArguments.Single(SelectArgument.XEqualY(keyCol, keyValue)),
        column = column,
        newValue = newValue
    )).getOrThrow()
}

/** The page's embedding bytes (pages.vec_embed). Derived data: no love letter, no menu tick. */
internal suspend fun setPageVecEmbed(pageId: String, vecEmbed: ByteArray) {
    setColumnWhere(
        table = PagesTableSchema.TABLE_NAME,
        keyCol = PagesTableSchema.pageId.name,
        keyValue = pageId,
        column = PagesTableSchema.vecEmbed.name,
        newValue = Col.Blob(vecEmbed)
    )
}

internal suspend fun updatePagesBlob(pageId: String, blob: ByteArray) {
    setColumnWhere(
        table = PagesTableSchema.TABLE_NAME,
        keyCol = PagesTableSchema.pageId.name,
        keyValue = pageId,
        column = PagesTableSchema.blobbedPage.name,
        newValue = Col.Blob(blob)
    )
}

internal suspend fun setPageIsDisabled(pageId: String, disabled: Boolean) {
    setColumnWhere(
        table = PagesTableSchema.TABLE_NAME,
        keyCol = PagesTableSchema.pageId.name,
        keyValue = pageId,
        column = PagesTableSchema.pageIsDisabled.name,
        newValue = Col.Text(if (disabled) "true" else "false")
    )
}

internal suspend fun setPageIsMainMenuPage(pageId: String, inMainMenu: Boolean) {
    setColumnWhere(
        table = PagesTableSchema.TABLE_NAME,
        keyCol = PagesTableSchema.pageId.name,
        keyValue = pageId,
        column = PagesTableSchema.isMainMenuPage.name,
        newValue = Col.Text(inMainMenu.toString())
    )
}

/** Only the page's title row carries the flag; web does the same in `mark_title_block_for_page_main_menu_status`. */
internal suspend fun markTitleBlockForPageMainMenuStatus(pageId: String, inMainMenu: Boolean) {
    DbManager.editColInRowWhere(EditColInRowWhereIn(
        tableName = EveryBlockInExistenceTableSchema.TABLE_NAME,
        whereClause = SelectArguments.Two(
            first = SelectArgument.XEqualY(EveryBlockInExistenceTableSchema.isTitle.name, "true"),
            join = JoinType.AND,
            second = SelectArgument.XEqualY(
                EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name, pageId
            )
        ),
        column = EveryBlockInExistenceTableSchema.isPartOfMainMenuPage.name,
        newValue = Col.Text(inMainMenu.toString())
    )).getOrThrow()
}

internal suspend fun insertPageRow(
    pageId: String,
    isMainMenuPage: Boolean,
    blobbedPage: ByteArray,
    version: ByteArray
) {
    val row = newPageRow(pageId, isMainMenuPage, blobbedPage, version)
    DbManager.insertData(InsertDataIn(PagesTableSchema.TABLE_NAME, row)).getOrThrow()
}

internal suspend fun insertBlockRow(
    isTitle: Boolean,
    isPartOfMainMenuPage: Boolean,
    content: String,
    blockId: String,
    pageId: String,
    fracPosition: String,
    meta: String
) {
    // newEveryBlockInExistenceRow writes page_is_disabled = "false", which is
    // right for a live page and the common case. A block added to an
    // already-disabled page — a remote edit landing after the disable letter —
    // used to come in enabled, so the page held live rows among disabled ones
    // and isPageDisabled (which reads one row of the page) could answer either
    // way. Mirror the page's own row instead.
    val pageIsDisabled = getPageIsDisabled(pageId).getOrElse { false }
    var row = newEveryBlockInExistenceRow(
        isTitle = isTitle,
        isPartOfMainMenuPage = isPartOfMainMenuPage,
        content = content,
        myIdAsGivenByYrs = blockId,
        idOfPageIBelongTo = pageId,
        fracPosition = fracPosition,
        meta = meta
    )
    row = row.map { value ->
        if (value.columnName == EveryBlockInExistenceTableSchema.pageIsDisabled.name) {
            value.copy(value = Col.Text(pageIsDisabled.toString()))
        } else {
            value
        }
    }
    DbManager.insertData(InsertDataIn(EveryBlockInExistenceTableSchema.TABLE_NAME, row)).getOrThrow()
}

internal suspend fun insertBlockRowAndGetId(
    isTitle: Boolean,
    isPartOfMainMenuPage: Boolean,
    content: String,
    blockId: String,
    pageId: String,
    fracPosition: String,
    meta: String
): Long {
    val row = newEveryBlockInExistenceRow(
        isTitle = isTitle,
        isPartOfMainMenuPage = isPartOfMainMenuPage,
        content = content,
        myIdAsGivenByYrs = blockId,
        idOfPageIBelongTo = pageId,
        fracPosition = fracPosition,
        meta = meta
    )
    val out = DbManager.insertDataAndGetCol(InsertDataAndGetColIn(
        tableName = EveryBlockInExistenceTableSchema.TABLE_NAME,
        values = row,
        columnToReturn = "id"
    )).getOrThrow()
    return (out.value as Col.Integer).v1
}

// Both the block id and the page id, not just the block id.
//
// A cross-page move reuses the block id: the pair of letters is "remove it from
// page A, add it to page B, same id". If B's letter lands first, a delete keyed
// on the block id alone matches the row on B as well and the block disappears
// from the page it was just moved to.
internal suspend fun deleteEveryBlockRow(blockId: String, pageId: String) {
    DbManager.deleteRowWhere(DeleteRowWhereIn(
        tableName = EveryBlockInExistenceTableSchema.TABLE_NAME,
        arguments = SelectArguments.Two(
            SelectArgument.XEqualY(
                EveryBlockInExistenceTableSchema.myIdAsGivenByYrs.name, blockId
            ),
            JoinType.AND,
            SelectArgument.XEqualY(
                EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name, pageId
            )
        )
    )).getOrThrow()
}

internal suspend fun updateBlockFrac(blockId: String, newFrac: String) {
    setColumnWhere(
        table = EveryBlockInExistenceTableSchema.TABLE_NAME,
        keyCol = EveryBlockInExistenceTableSchema.myIdAsGivenByYrs.name,
        keyValue = blockId,
        column = EveryBlockInExistenceTableSchema.fracPosition.name,
        newValue = Col.Text(newFrac)
    )
}

internal suspend fun updateBlockContent(blockId: String, newContent: String) {
    setColumnWhere(
        table = EveryBlockInExistenceTableSchema.TABLE_NAME,
        keyCol = EveryBlockInExistenceTableSchema.myIdAsGivenByYrs.name,
        keyValue = blockId,
        column = EveryBlockInExistenceTableSchema.content.name,
        newValue = Col.Text(newContent)
    )
}

internal suspend fun updateBlockMeta(blockId: String, newMeta: String) {
    setColumnWhere(
        table = EveryBlockInExistenceTableSchema.TABLE_NAME,
        keyCol = EveryBlockInExistenceTableSchema.myIdAsGivenByYrs.name,
        keyValue = blockId,
        column = EveryBlockInExistenceTableSchema.meta.name,
        newValue = Col.Text(newMeta)
    )
}

internal suspend fun markAllBlocksForPageDisabled(pageId: String) {
    setColumnWhere(
        table = EveryBlockInExistenceTableSchema.TABLE_NAME,
        keyCol = EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
        keyValue = pageId,
        column = EveryBlockInExistenceTableSchema.pageIsDisabled.name,
        newValue = Col.Text("true")
    )
}

internal suspend fun markAllBlocksForPageEnabled(pageId: String) {
    setColumnWhere(
        table = EveryBlockInExistenceTableSchema.TABLE_NAME,
        keyCol = EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name,
        keyValue = pageId,
        column = EveryBlockInExistenceTableSchema.pageIsDisabled.name,
        newValue = Col.Text("false")
    )
}

internal suspend fun insertClientLoveLetter(
    snapshotOfEdit: ByteArray,
    loveLetterSketch: ByteArray,
    sessionId: String,
    targetId: String
) {
    val row = newClientLoveLetterRow(snapshotOfEdit, loveLetterSketch, sessionId, targetId)
    DbManager.insertData(InsertDataIn(ClientLoveLetterTableSchema.TABLE_NAME, row)).getOrThrow()
}
