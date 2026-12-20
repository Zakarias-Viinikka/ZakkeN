package z.zndroid.page_input_executor

import android.util.Log
import kotlinx.coroutines.delay
import z.zndroid.complex_state.plexgetEditingLockedUntracked
import z.zndroid.complex_state.page_input_queue.ItemOutcome
import z.zndroid.complex_state.page_input_queue.nowMs

/**
 * Reconcile, re-queueing while the editor is ahead, up to
 * [RECONCILE_MAX_ATTEMPTS]. After that the editor wins: the app's copy and the
 * mark are both set from the editor's text and the giving-up is logged loudly,
 * because otherwise the app and the editor stay diverged forever.
 */
internal suspend fun applyReconcile(blockId: String, attemptsSoFar: Int): ItemOutcome {
    val handle = z.zndroid.complex_state.page_input_queue.getEditorHandle(blockId)
        ?: return ItemOutcome.Finished // not mounted; it pulls the text when it mounts

    return when (reconcileEditorTextWithContentWhenContentChangedFromOutside(handle)) {
        is ReconcileOutcome.EditorIsAhead -> {
            val nextAttempt = attemptsSoFar + 1
            if (nextAttempt > RECONCILE_MAX_ATTEMPTS) {
                val editorText = handle.currentText()
                if (editorText == null) {
                    Log.e(
                        "PageInputExecutor",
                        "err_msg=block $blockId gave up reconciling but never answered with its " +
                            "text, method=applyReconcile, " +
                            "file=page_input_executor/MainForReconcilingEditorTextBeforeInput.kt",
                    )
                } else {
                    handle.setLastTextReportedByEditor(editorText)
                    handle.setAppText(editorText)
                }
                Log.e(
                    "PageInputExecutor",
                    "page input executor: giving up reconciling block $blockId after " +
                        "$RECONCILE_MAX_ATTEMPTS attempts; the editor wins",
                )
            } else {
                val caller = z.zndroid.complex_state.page_input_queue
                    .plexgetPageInputQueueCallerHandle()
                if (caller == null) {
                    Log.e(
                        "PageInputExecutor",
                        "err_msg=page input queue is not initialized, method=applyReconcile, " +
                            "file=page_input_executor/MainForReconcilingEditorTextBeforeInput.kt",
                    )
                } else {
                    caller.pushReconcileBlockWithContent(blockId, nextAttempt)
                }
            }
            ItemOutcome.Finished
        }
        else -> ItemOutcome.Finished
    }
}

/**
 * Reconcile before any input is applied, and report the case where the editor has
 * text of its own. Mirror of web's `reconcile_before_input`. Called by the typed
 * text and key press paths. EditorIsAhead is only logged (no re-queue): the input
 * is applied to the editor's own text, which wins.
 */
suspend fun reconcileBeforeInput(
    handle: z.zndroid.complex_state.page_input_queue.EditorHandle,
    what: String,
) {
    when (reconcileEditorTextWithContentWhenContentChangedFromOutside(handle)) {
        is ReconcileOutcome.EditorIsAhead -> Log.w(
            "PageInputExecutor",
            "page input executor: block ${handle.blockId} had unreported text before $what; " +
                "the editor's text wins and the input is applied to it",
        )
        is ReconcileOutcome.Failed -> Log.e(
            "PageInputExecutor",
            "err_msg=reconcile failed for block ${handle.blockId} before $what, " +
                "method=reconcileBeforeInput, " +
                "file=page_input_executor/MainForReconcilingEditorTextBeforeInput.kt",
        )
        else -> {}
    }
}

/**
 * Waits while an incoming letter is being merged into the open page. Typed text,
 * keys and editor reports wait (this is what stops keystrokes being applied
 * under a merge); caret placement and reconcile do not, because remote merges
 * push their text while locked. Mirror of web's `wait_while_editing_is_locked`:
 * after [EDITING_LOCK_MAX_WAIT_MS] it logs and returns, and the caller applies
 * anyway.
 */
suspend fun waitWhileEditingIsLocked(blockId: String) {
    val started = nowMs()
    while (plexgetEditingLockedUntracked()) {
        if (nowMs() - started >= EDITING_LOCK_MAX_WAIT_MS) {
            Log.e(
                "PageInputExecutor",
                "err_msg=block $blockId waited $EDITING_LOCK_MAX_WAIT_MS ms for the editing " +
                    "lock; applying anyway, method=waitWhileEditingIsLocked, " +
                    "file=page_input_executor/MainForReconcilingEditorTextBeforeInput.kt",
            )
            return
        }
        delay(16)
    }
}
