package z.zndroid.sync.owner_of_interacting_with_server

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import rustlib.data_builder_for_operations_that_need_to_be_correct.changeMainMenuStatusFromReceivedLetter
import rustlib.data_builder_for_operations_that_need_to_be_correct.createPageFromReceivedSnapshot
import rustlib.data_builder_for_operations_that_need_to_be_correct.disablePageFromReceivedLetter
import rustlib.data_builder_for_operations_that_need_to_be_correct.editExistingPage
import rustlib.data_builder_for_operations_that_need_to_be_correct.enablePageFromReceivedLetter
import rustlib.love_letter.LoveLetter
import rustlib.my_yrs_lib.BossOfYrs
import rustlib.my_yrs_lib.docFromSnapshot
import uniffi.protocol.GetDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import z.zndroid.DbManager
import z.zndroid.Storage.StorageAccess
import z.zndroid.WriteLock
import z.zndroid.complex_state.withEditingLock
import z.zndroid.components.GlobalPopupManager
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getPageBlob
import z.zndroid.db.reads.isMainMenuPage
import z.zndroid.db.schema.PagesTableSchema
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.editor.PageSession
import z.zndroid.executor.changeMainMenuStatusFromReceivedLetterRequiresDbActions
import z.zndroid.executor.createPageFromReceivedSnapshotRequiresDbActions
import z.zndroid.executor.disablePageFromReceivedLetterRequiresDbActions
import z.zndroid.executor.editExistingPageRequiresDbActions
import z.zndroid.executor.enablePageFromReceivedLetterRequiresDbActions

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
 *
 * Mirrors web's `main_for_applying_love_letter_from_server_to_app.rs`: one
 * builder + executor per letter kind (the old merge-plan layer is gone).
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
        is LoveLetter.CreateGroup -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.RemoveGroup -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.MoveGroup -> applyBlob(letter.targetPageId, letter.snapshotOfEdit)
        is LoveLetter.DisablePage -> applyPageDisabledChange(letter.pageId, true)
        is LoveLetter.EnablePage -> applyPageDisabledChange(letter.pageId, false)
        is LoveLetter.ChangeMainMenuStatus ->
            applyMainMenuStatusChange(letter.pageId, letter.isMainMenuPage)
    }
}

/**
 * Mirror of web's `apply_main_menu_status_change`: page must exist, then two
 * table writes under syncMayRun. No yrs doc involved, and nothing is open-page
 * refreshed (the flag is not block text).
 */
private suspend fun applyMainMenuStatusChange(
    pageId: String,
    isMainMenuPage: Boolean,
): ApplyResult = inWriteTx<ApplyResult> {
    if (!syncMayRun()) {
        ApplyResult.Gated
    } else if (!pageExists(pageId)) {
        ApplyResult.UnknownPage(pageId)
    } else {
        val ctx = changeMainMenuStatusFromReceivedLetter(pageId, isMainMenuPage)
        changeMainMenuStatusFromReceivedLetterRequiresDbActions(ctx).getOrThrow()
        ApplyResult.Applied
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
        val userId = StorageAccess.getUserId()
        val time = System.currentTimeMillis().toString()
        val ctx = createPageFromReceivedSnapshot(pageId, isMainMenuPage, snapshot, userId, time)
        createPageFromReceivedSnapshotRequiresDbActions(ctx).getOrThrow()
        // The builder made its own throwaway doc; this one is kept for the
        // mirror check and then destroyed.
        val boss = docFromSnapshot(snapshot, userId, pageId, time)
        try {
            fixIfMismatch(pageId, isMainMenuPage, boss)
        } finally {
            boss.destroy()
        }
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
            if (disabled) {
                val ctx = disablePageFromReceivedLetter(pageId)
                disablePageFromReceivedLetterRequiresDbActions(ctx).getOrThrow()
            } else {
                val ctx = enablePageFromReceivedLetter(pageId)
                enablePageFromReceivedLetterRequiresDbActions(ctx).getOrThrow()
            }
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

/**
 * Must run inside inWriteTx. Merges the snapshot into the page's yrs doc via
 * web's `edit_existing_page` builder, writes the blob, and rebuilds the
 * mirror from the doc if it disagrees.
 */
private suspend fun mergeBlobInTx(
    pageId: String,
    snapshot: ByteArray,
    merge: LiveDocMerge?,
): ApplyResult {
    if (!pageExists(pageId)) return ApplyResult.UnknownPage(pageId)
    val isMain = isMainMenuPage(pageId)
    val open = OpenPageRegistry.get(pageId)
    if (open != null) {
        // Recorded BEFORE the merge: from here on the doc may be ahead of the db,
        // including when editExistingPage itself throws half way through.
        merge?.session = open
        applyEditExistingPage(pageId, snapshot, isMain, open.boss)
    } else {
        val userId = StorageAccess.getUserId()
        val blob = getPageBlob(pageId).getOrThrow()
        val boss = docFromSnapshot(blob, userId, pageId, System.currentTimeMillis().toString())
        try {
            applyEditExistingPage(pageId, snapshot, isMain, boss)
        } finally {
            boss.destroy()
        }
    }
    return ApplyResult.Applied
}

private suspend fun applyEditExistingPage(
    pageId: String,
    snapshot: ByteArray,
    isMainMenuPage: Boolean,
    boss: BossOfYrs,
) {
    val ctx = editExistingPage(pageId, snapshot, isMainMenuPage, boss)
    editExistingPageRequiresDbActions(ctx).getOrThrow()
    fixIfMismatch(pageId, isMainMenuPage, boss)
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