package z.zndroid.sync.owner_of_interacting_with_server

import rustlib.data_builder_for_operations_that_need_to_be_correct.ExistingBlock
import rustlib.data_builder_for_operations_that_need_to_be_correct.MergePlan
import rustlib.data_builder_for_operations_that_need_to_be_correct.ReconcileOp
import rustlib.data_builder_for_operations_that_need_to_be_correct.buildMergeBlob
import rustlib.data_builder_for_operations_that_need_to_be_correct.buildMergeDisable
import rustlib.data_builder_for_operations_that_need_to_be_correct.buildMergeEnable
import rustlib.data_builder_for_operations_that_need_to_be_correct.buildMergeNewPage
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import rustlib.love_letter.LoveLetter
import z.zndroid.complex_state.withEditingLock
import z.zndroid.components.GlobalPopupManager
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.editor.PageSession
import rustlib.my_yrs_lib.docFromSnapshot
import uniffi.protocol.GetDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import z.zndroid.DbManager
import z.zndroid.Storage.StorageAccess
import z.zndroid.WriteLock
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getPageBlob
import z.zndroid.db.reads.isMainMenuPage
import z.zndroid.db.schema.PagesTableSchema
import z.zndroid.executor.deleteEveryBlockRow
import z.zndroid.executor.insertBlockRow
import z.zndroid.executor.insertPageRow
import z.zndroid.executor.markAllBlocksForPageDisabled
import z.zndroid.executor.markAllBlocksForPageEnabled
import z.zndroid.executor.setPageIsDisabled
import z.zndroid.executor.updateBlockContent
import z.zndroid.executor.updateBlockFrac
import z.zndroid.executor.updateBlockMeta
import z.zndroid.executor.updatePagesBlob

internal sealed class ApplyResult {
    object Applied : ApplyResult()
    class UnknownPage(val pageId: String) : ApplyResult()
    object Gated : ApplyResult()
}

/**
 * Apply one letter from the server to yrs + mirror. Does not touch
 * client_love_letter: received letters must not echo back to the server.
 * Throws on any db / yrs failure (the whole transaction rolls back).
 * The `when` has no else, so a new LoveLetter variant stops the build here.
 */
internal suspend fun applyLetter(letter: LoveLetter): ApplyResult {
    if (!syncMayRun()) return ApplyResult.Gated
    return when (letter) {
        is LoveLetter.CreateNewPage ->
            applyCreateNewPage(letter.pageId, letter.isMainMenuPage, letter.snapshotOfEdit)
        is LoveLetter.EditBlock -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.CreateNewBlock -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.CreateNewBlockWithId -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.MoveBlock -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.RemoveBlock -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        // The three group letters carry a snapshot like the block letters do;
        // the rows arrive through the merge plan like any other insert.
        is LoveLetter.CreateGroup -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.RemoveGroup -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.MoveGroup -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.DisablePage -> applyPageDisabledChange(letter.pageId, true)
        is LoveLetter.EnablePage -> applyPageDisabledChange(letter.pageId, false)
    }
}

/**
 * Holds the editing lock for [block], but only when [pageId] is open. A letter for
 * a page nobody is looking at has no editors to freeze and no live doc to
 * protect, and flipping `contenteditable` off on the open page's editors for
 * every unrelated letter would drop the soft keyboard under the user.
 *
 * The lock covers the whole open-page path, not just the merge: the flush that
 * runs before it (so no keystroke can queue an edit between the flush and the
 * merge), the merge and db write, and the refresh that brings the rows in line
 * (so typing resumes against the merged rows). The refresh pushes reconcile
 * items, and those do not wait on the lock. The lock never waits on the
 * executor, so holding it across the refresh cannot deadlock.
 */
private suspend fun <T> withEditingLockIfPageIsOpen(pageId: String, block: suspend () -> T): T =
    if (OpenPageRegistry.get(pageId) != null) withEditingLock(block) else block()

/** Lock order: WriteLock, then the db transaction. Same as every other writer. */
private suspend fun <T> inWriteTx(block: suspend () -> T): T =
    WriteLock.withLock { DbManager.withTransaction(block).getOrThrow() }

private suspend fun applyBlob(pageId: String, snapshot: ByteArray): ApplyResult {
    if (OpenPageRegistry.get(pageId) == null) {
        return mergeAndRefresh(pageId, snapshot)
    }
    val merge = LiveDocMerge()
    // The recovery wraps the lock, not the other way round, so it runs after the
    // lock has been released.
    return discardingTheOpenPagesDocIfTheMergeFails(pageId, merge) {
        withEditingLockIfPageIsOpen(pageId) {
            mergeAndRefresh(pageId, snapshot, merge)
        }
    }
}

private suspend fun mergeAndRefresh(
    pageId: String,
    snapshot: ByteArray,
    merge: LiveDocMerge? = null,
): ApplyResult {
    flushOpenPage(pageId)
    val result = inWriteTx<ApplyResult> {
        if (!syncMayRun()) ApplyResult.Gated else mergeBlobInTx(pageId, snapshot, merge)
    }
    merge?.dbWriteDone = true
    if (result is ApplyResult.Applied) refreshOpenPage(pageId)
    return result
}

private suspend fun applyCreateNewPage(
    pageId: String,
    isMainMenuPage: Boolean,
    snapshot: ByteArray
): ApplyResult {
    // createNewPageLocked merges into the open page's live doc when the page
    // already exists, so this branch takes the lock like applyBlob. A page that
    // does not exist yet is not open, and the helper then takes no lock.
    if (OpenPageRegistry.get(pageId) == null) {
        return createNewPageAndRefresh(pageId, isMainMenuPage, snapshot)
    }
    val merge = LiveDocMerge()
    return discardingTheOpenPagesDocIfTheMergeFails(pageId, merge) {
        withEditingLockIfPageIsOpen(pageId) {
            createNewPageAndRefresh(pageId, isMainMenuPage, snapshot, merge)
        }
    }
}

private suspend fun createNewPageAndRefresh(
    pageId: String,
    isMainMenuPage: Boolean,
    snapshot: ByteArray,
    merge: LiveDocMerge? = null,
): ApplyResult {
    flushOpenPage(pageId)
    val result = createNewPageLocked(pageId, isMainMenuPage, snapshot, merge)
    merge?.dbWriteDone = true
    if (result is ApplyResult.Applied) refreshOpenPage(pageId)
    return result
}

private suspend fun createNewPageLocked(
    pageId: String,
    isMainMenuPage: Boolean,
    snapshot: ByteArray,
    merge: LiveDocMerge?,
): ApplyResult = inWriteTx<ApplyResult> {
    if (!syncMayRun()) {
        ApplyResult.Gated
    } else if (pageExists(pageId)) {
        mergeBlobInTx(pageId, snapshot, merge)
    } else {
        val plan = buildMergeNewPage(
            pageId,
            isMainMenuPage,
            snapshot,
            StorageAccess.getUserId(),
            System.currentTimeMillis().toString()
        )
        executePlan(plan)
        ApplyResult.Applied
    }
}

private suspend fun applyPageDisabledChange(pageId: String, disabled: Boolean): ApplyResult =
    inWriteTx<ApplyResult> {
        if (!syncMayRun()) {
            ApplyResult.Gated
        } else if (!pageExists(pageId)) {
            ApplyResult.UnknownPage(pageId)
        } else {
            val plan = if (disabled) buildMergeDisable(pageId) else buildMergeEnable(pageId)
            executePlan(plan)
            if (OpenPageRegistry.get(pageId) != null) {
                if (disabled) {
                    GlobalPopupManager.showError(
                        "This page was disabled from another client. You can keep working on it, but it won't appear in the menu anymore."
                    )
                } else {
                    GlobalPopupManager.show(
                        "This page was enabled from another client. It is back in the menu."
                    )
                }
            }
            ApplyResult.Applied
        }
    }

/** Must run inside inWriteTx. */
private suspend fun mergeBlobInTx(
    pageId: String,
    snapshot: ByteArray,
    merge: LiveDocMerge?,
): ApplyResult {
    if (!pageExists(pageId)) return ApplyResult.UnknownPage(pageId)
    val existing = getBlocksForPageOrdered(pageId).getOrThrow().map {
        ExistingBlock(it.blockId, it.content, it.fracPosition, it.isTitle, it.meta)
    }
    val isMain = isMainMenuPage(pageId)
    val open = OpenPageRegistry.get(pageId)
    val plan = if (open != null) {
        // Recorded BEFORE the merge: from here on the doc may be ahead of the db,
        // including when buildMergeBlob itself throws half way through.
        merge?.session = open
        // Merge into the open page's live doc, like web's pick_boss_for_page.
        buildMergeBlob(pageId, snapshot, existing, isMain, open.boss)
    } else {
        val userId = StorageAccess.getUserId()
        val blob = getPageBlob(pageId).getOrThrow()
        val boss = docFromSnapshot(blob, userId, pageId, System.currentTimeMillis().toString())
        try {
            buildMergeBlob(pageId, snapshot, existing, isMain, boss)
        } finally {
            boss.destroy()
        }
    }
    executePlan(plan)
    return ApplyResult.Applied
}

private suspend fun pageExists(pageId: String): Boolean {
    val out = DbManager.getData(
        GetDataIn(
            PagesTableSchema.TABLE_NAME,
            SelectArguments.Single(SelectArgument.XEqualY(PagesTableSchema.pageId.name, pageId)),
            listOf(PagesTableSchema.id.name)
        )
    ).getOrThrow()
    return out.rows.isNotEmpty()
}

/**
 * Write out the open page's queued edits before merging into its doc.
 * Must run before taking WriteLock (the flush takes it itself).
 */
private suspend fun flushOpenPage(pageId: String) {
    OpenPageRegistry.get(pageId)?.flush()
}

/** After a merge: show the merged blocks in the open page. Never throws. */
private suspend fun refreshOpenPage(pageId: String) {
    val open = OpenPageRegistry.get(pageId) ?: return
    try {
        open.applyRemoteRows { getBlocksForPageOrdered(pageId).getOrThrow() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("SyncApply", "refresh open page $pageId failed", e)
    }
}

/**
 * Kotlin side of web's apply_merge_plan. Must run inside inWriteTx.
 *
 * `internal` (not `private`) because import needs it: import builds fresh
 * pages via `buildMergeNewPage` — same builder the bootstrap path uses —
 * and writes them out here. Import must NOT go through [applyLetter], which
 * would refuse to run because [syncMayRun] is false during an import.
 */
internal suspend fun executePlan(plan: MergePlan) {
    val newPage = plan.isNewPage
    val blob = plan.newBlob
    if (newPage != null) {
        val b = blob ?: throw IllegalStateException("merge plan for new page ${plan.pageId} has no blob")
        insertPageRow(plan.pageId, newPage.isMainMenuPage, b, newPage.version)
    } else if (blob != null) {
        updatePagesBlob(plan.pageId, blob)
    }

    if (plan.setPageDisabled) {
        setPageIsDisabled(plan.pageId, true)
        markAllBlocksForPageDisabled(plan.pageId)
    } else if (plan.setPageEnabled) {
        setPageIsDisabled(plan.pageId, false)
        markAllBlocksForPageEnabled(plan.pageId)
    }

    for (op in plan.reconcile) {
        when (op) {
            is ReconcileOp.Insert -> insertBlockRow(
                op.isTitle,
                plan.isMainMenuPage,
                op.content,
                op.blockId,
                plan.pageId,
                op.fracPosition,
                op.meta
            )
            is ReconcileOp.UpdateContent -> updateBlockContent(op.blockId, op.newContent)
            is ReconcileOp.UpdateMeta -> updateBlockMeta(op.blockId, op.newMeta)
            is ReconcileOp.UpdateFrac -> updateBlockFrac(op.blockId, op.newFracPosition)
            is ReconcileOp.Delete -> deleteEveryBlockRow(op.blockId, plan.pageId)
        }
    }
}

/**
 * Which open page's live doc one merge ran against, and whether its db write got
 * through. Written by [mergeBlobInTx] (`session`, just before the doc is mutated)
 * and by its caller (`dbWriteDone`, once the transaction has committed).
 * [session] stays null when the page is not open, and then there is nothing to
 * discard.
 */
private class LiveDocMerge {
    @Volatile var session: PageSession? = null
    @Volatile var dbWriteDone: Boolean = false
}

/** One popup per process, like web's ALREADY_SHOWN. */
private val failedMergePopupShown = java.util.concurrent.atomic.AtomicBoolean(false)

/**
 * Android's version of web's `discard_the_open_pages_doc` trigger. If [block]
 * throws after the merge had already been applied to the open page's live doc
 * but before the db write committed, the doc holds a merge the db does not have:
 * the transaction rolled back, the doc cannot. Cancellation counts too, so the
 * recovery runs under NonCancellable. The original exception is always rethrown,
 * so the letter is not acked and the server redelivers it.
 *
 * Runs after [block] has unwound, so the editing lock is already released.
 */
private suspend fun <T> discardingTheOpenPagesDocIfTheMergeFails(
    pageId: String,
    merge: LiveDocMerge,
    block: suspend () -> T,
): T {
    try {
        return block()
    } catch (e: Throwable) {
        val expected = merge.session
        if (expected != null && !merge.dbWriteDone) {
            // Marked synchronously, before the dispatch to Main: ViewPage's
            // onDispose can close this session on another path while we are on
            // our way to Main, and a close that ran before the mark would flush
            // the poisoned queue to the db. Once marked, every flush drops.
            expected.markTheDocAsAheadOfTheDb()
            withContext(NonCancellable) {
                try {
                    discardTheOpenPagesDoc(pageId, expected, e)
                } catch (recoveryError: Throwable) {
                    Log.e(
                        "SyncApply",
                        "err_msg=the recovery after a failed merge into page $pageId itself " +
                            "failed: ${recoveryError.message}, " +
                            "method=discardingTheOpenPagesDocIfTheMergeFails, " +
                            "file=sync/owner_of_interacting_with_server/ApplyLetter.kt",
                        recoveryError,
                    )
                }
            }
        }
        throw e
    }
}

/**
 * Throws away the open page's session so it is rebuilt from the db, through
 * ViewPage's existing reload path. [expected] is the session the merge ran
 * against: if the registry no longer holds that same session (the page was
 * closed, or already reloaded), something replaced the doc and there is nothing
 * to discard. Runs on Main, where the rebuild request and the popup belong.
 */
private suspend fun discardTheOpenPagesDoc(
    pageId: String,
    expected: PageSession,
    cause: Throwable,
) {
    withContext(Dispatchers.Main) {
        if (OpenPageRegistry.get(pageId) !== expected) {
            Log.w(
                "SyncApply",
                "the merge into page $pageId failed, but that page's session was closed or " +
                    "replaced first, so there is no doc to discard, " +
                    "method=discardTheOpenPagesDoc, " +
                    "file=sync/owner_of_interacting_with_server/ApplyLetter.kt",
            )
            return@withContext
        }
        Log.e(
            "SyncApply",
            "err_msg=the merge into page $pageId failed after it had already been applied to " +
                "the open page's live doc: ${cause.message}. The page is being rebuilt from " +
                "the db, method=discardTheOpenPagesDoc, " +
                "file=sync/owner_of_interacting_with_server/ApplyLetter.kt",
            cause,
        )
        if (!failedMergePopupShown.getAndSet(true)) {
            GlobalPopupManager.showError(
                "Something broke while applying an edit from another device, and it wasn't " +
                    "supposed to.\n\n" +
                    "Your own typing is saved. The edit that failed was dropped from this " +
                    "window and the page has been put back to what is stored, so you are not " +
                    "looking at anything that only existed here.\n\n" +
                    "The server still has that edit, so it will arrive again. If this keeps " +
                    "happening, going back and reopening the page is the safe move and you " +
                    "will not lose anything by it.\n\n" +
                    "What to report\n" +
                    "- that you saw this message\n" +
                    "- what was being edited on the other device\n" +
                    "- whether the page looked wrong before it reloaded",
            )
        }
        // The session was already marked by the catch that called us, and the
        // batcher now refuses to write, so this reload cannot flush the queue
        // into the poisoned doc.
        expected.requestRebuildFromDb()
    }
}
