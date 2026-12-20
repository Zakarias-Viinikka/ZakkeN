package z.zndroid.executor

import rustlib.data_builder_for_operations_that_need_to_be_correct.*

suspend fun insertPageRequiresThreeDbInserts(pageCtx: EverythingToInsertForNewPage): Result<Long> {
    return runCatching {
        insertPageRow(
            pageId = pageCtx.pageToInsert.pageId,
            isMainMenuPage = pageCtx.pageToInsert.isMainMenuPage,
            blobbedPage = pageCtx.pageToInsert.blobbedPage,
            version = pageCtx.pageToInsert.version
        )
        val titleId = insertBlockRowAndGetId(
            isTitle = true,
            isPartOfMainMenuPage = pageCtx.blocksToInsert.titleBlock.isPartOfMainMenuPage,
            content = pageCtx.blocksToInsert.titleBlock.content,
            blockId = pageCtx.blocksToInsert.titleBlock.myIdAsGivenByYrs,
            pageId = pageCtx.blocksToInsert.titleBlock.idOfPageIBelongTo,
            fracPosition = pageCtx.blocksToInsert.titleBlock.fracPosition,
            meta = ""
        )
        insertBlockRow(
            isTitle = false,
            isPartOfMainMenuPage = pageCtx.blocksToInsert.normalBlock.isPartOfMainMenuPage,
            content = pageCtx.blocksToInsert.normalBlock.content,
            blockId = pageCtx.blocksToInsert.normalBlock.myIdAsGivenByYrs,
            pageId = pageCtx.blocksToInsert.normalBlock.idOfPageIBelongTo,
            fracPosition = pageCtx.blocksToInsert.normalBlock.fracPosition,
            meta = ""
        )
        insertClientLoveLetter(
            snapshotOfEdit = pageCtx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = pageCtx.clientLoveLetter.loveLetterSketch,
            sessionId = pageCtx.clientLoveLetter.sessionId,
            targetId = pageCtx.clientLoveLetter.targetId
        )
        titleId
    }
}

suspend fun editBlockRequiresThreeDbInserts(ctx: EverythingForEditBlock): Result<Unit> {
    return runCatching {
        updatePagesBlob(ctx.pagesUpdate.pageId, ctx.pagesUpdate.yrsBlob)
        updateBlockContent(ctx.everyBlockInExistenceUpdate.blockId, ctx.everyBlockInExistenceUpdate.newContent)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

suspend fun disabledPageRequiresThreeDbActions(ctx: EverythingForDisablePage): Result<Unit> {
    return runCatching {
        setPageIsDisabled(ctx.pageId, true)
        markAllBlocksForPageDisabled(ctx.pageId)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

suspend fun enabledPageRequiresThreeDbActions(ctx: EverythingForEnablePage): Result<Unit> {
    return runCatching {
        setPageIsDisabled(ctx.pageId, false)
        markAllBlocksForPageEnabled(ctx.pageId)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

/** Mirror of web's `change_main_menu_status_requires_three_db_actions`. The flag is not yrs data. */
suspend fun changeMainMenuStatusRequiresThreeDbActions(
    ctx: EverythingForChangeMainMenuStatus
): Result<Unit> {
    return runCatching {
        setPageIsMainMenuPage(ctx.pageId, ctx.isMainMenuPage)
        markTitleBlockForPageMainMenuStatus(ctx.pageId, ctx.isMainMenuPage)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

/** Mirror of web's `change_main_menu_status_from_received_letter_requires_db_actions`. */
suspend fun changeMainMenuStatusFromReceivedLetterRequiresDbActions(
    ctx: EverythingForChangingMainMenuStatusFromReceivedLetter
): Result<Unit> {
    return runCatching {
        setPageIsMainMenuPage(ctx.pageId, ctx.isMainMenuPage)
        markTitleBlockForPageMainMenuStatus(ctx.pageId, ctx.isMainMenuPage)
    }
}

/** Mirror of web's `disable_page_from_received_letter_requires_db_actions`. */
suspend fun disablePageFromReceivedLetterRequiresDbActions(
    ctx: EverythingForDisablingPageFromReceivedLetter
): Result<Unit> {
    return runCatching {
        setPageIsDisabled(ctx.pageId, true)
        markAllBlocksForPageDisabled(ctx.pageId)
    }
}

/** Mirror of web's `enable_page_from_received_letter_requires_db_actions`. */
suspend fun enablePageFromReceivedLetterRequiresDbActions(
    ctx: EverythingForEnablingPageFromReceivedLetter
): Result<Unit> {
    return runCatching {
        setPageIsDisabled(ctx.pageId, false)
        markAllBlocksForPageEnabled(ctx.pageId)
    }
}

/** Mirror of web's `create_page_from_received_snapshot_requires_db_actions`. */
suspend fun createPageFromReceivedSnapshotRequiresDbActions(
    ctx: EverythingForCreatingPageFromReceivedSnapshot
): Result<Unit> {
    return runCatching {
        insertPageRow(
            pageId = ctx.pageId,
            isMainMenuPage = ctx.isMainMenuPage,
            blobbedPage = ctx.blobbedPage,
            version = ctx.version
        )
    }
}

/**
 * Mirror of web's `edit_existing_page_requires_db_actions`: the builder has
 * already merged the snapshot into the doc; this writes the merged blob.
 */
suspend fun editExistingPageRequiresDbActions(
    ctx: EverythingForEditingExistingPage
): Result<Unit> {
    return runCatching {
        updatePagesBlob(ctx.pageId, ctx.newBlob)
    }
}

suspend fun addBlockRequiresThreeDbActions(ctx: EverythingForAddBlock): Result<Unit> {
    return runCatching {
        updatePagesBlob(ctx.pagesUpdate.pageId, ctx.pagesUpdate.yrsBlob)
        insertBlockRow(
            isTitle = false,
            isPartOfMainMenuPage = ctx.everyBlockInExistenceInsert.isPartOfMainMenuPage,
            content = ctx.everyBlockInExistenceInsert.content,
            blockId = ctx.everyBlockInExistenceInsert.myIdAsGivenByYrs,
            pageId = ctx.everyBlockInExistenceInsert.idOfPageIBelongTo,
            fracPosition = ctx.everyBlockInExistenceInsert.fracPosition,
            meta = ctx.everyBlockInExistenceInsert.meta
        )
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

suspend fun moveBlockRequiresThreeDbActions(ctx: EverythingForMoveBlock): Result<Unit> {
    return runCatching {
        updatePagesBlob(ctx.pagesUpdate.pageId, ctx.pagesUpdate.yrsBlob)
        updateBlockFrac(ctx.blockId, ctx.newFracPosition)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

suspend fun deleteBlockRequiresThreeDbActions(ctx: EverythingForDeleteBlock): Result<Unit> {
    return runCatching {
        updatePagesBlob(ctx.pagesUpdate.pageId, ctx.pagesUpdate.yrsBlob)
        deleteEveryBlockRow(ctx.blockId, ctx.pagesUpdate.pageId)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

/** Mirror of web's `create_group_requires_three_db_actions`. */
suspend fun createGroupRequiresThreeDbActions(ctx: EverythingForCreateGroup): Result<Unit> {
    return runCatching {
        updatePagesBlob(ctx.pagesUpdate.pageId, ctx.pagesUpdate.yrsBlob)
        for (insert in listOf(ctx.groupStartInsert, ctx.groupEndInsert)) {
            insertBlockRow(
                isTitle = false,
                isPartOfMainMenuPage = insert.isPartOfMainMenuPage,
                content = insert.content,
                blockId = insert.myIdAsGivenByYrs,
                pageId = insert.idOfPageIBelongTo,
                fracPosition = insert.fracPosition,
                meta = insert.meta
            )
        }
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

/** Mirror of web's `remove_group_requires_three_db_actions`. */
suspend fun removeGroupRequiresThreeDbActions(ctx: EverythingForRemoveGroup): Result<Unit> {
    return runCatching {
        val pageId = ctx.pagesUpdate.pageId
        updatePagesBlob(pageId, ctx.pagesUpdate.yrsBlob)
        deleteEveryBlockRow(ctx.groupStartBlockId, pageId)
        deleteEveryBlockRow(ctx.groupEndBlockId, pageId)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}

/** Mirror of web's `edit_block_meta_requires_three_db_actions`. */
suspend fun editBlockMetaRequiresThreeDbActions(ctx: EverythingForEditBlockMeta): Result<Unit> {
    return runCatching {
        updatePagesBlob(ctx.pagesUpdate.pageId, ctx.pagesUpdate.yrsBlob)
        updateBlockMeta(ctx.blockId, ctx.newMeta)
        insertClientLoveLetter(
            snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
            loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
            sessionId = ctx.clientLoveLetter.sessionId,
            targetId = ctx.clientLoveLetter.targetId
        )
    }
}
