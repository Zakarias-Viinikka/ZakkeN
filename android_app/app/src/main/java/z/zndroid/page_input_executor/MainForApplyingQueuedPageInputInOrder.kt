package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.ExecutorHandle
import z.zndroid.complex_state.page_input_queue.ExecutorMessage
import z.zndroid.complex_state.page_input_queue.ItemOutcome
import z.zndroid.complex_state.page_input_queue.QueuedInput
import z.zndroid.complex_state.page_input_queue.getEditorHandleByEditorId
import z.zndroid.complex_state.page_input_queue.nowMs
import z.zndroid.complex_state.page_input_queue.waitForEditorHandle

/**
 * Main for the page input executor: the one task that applies queued user input
 * to editors, strictly in capture order, one item in flight at a time.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/page_input_executor/main_for_applying_queued_page_input_in_order.rs.
 *
 * Spawned once from main, next to the queue that feeds it. Nothing in the app
 * moves a keyboard or a caret while an item is being applied, so "one item in
 * flight" is what makes the ordering true rather than merely likely.
 *
 * `currentTarget`: the block id the next item applies to. Set when a caret
 * placement completes and when a pointerdown item is applied. It survives
 * [ExecutorMessage.QueueWentIdle] (a letter captured before the placement can
 * arrive after it); a target whose block has unmounted is ignored.
 *
 * Android difference from web, and the reason this file has more timeouts than
 * web's: every editor call on Android is asynchronous. A read answers through a
 * callback that can arrive after the next item would have started. Every such
 * wait here is bounded, and hitting the bound is reported, never silent. There
 * is no polling.
 */
const val EDITOR_READY_TIMEOUT_MS: Long = 2000
const val STRUCTURAL_DESTINATION_TIMEOUT_MS: Long = 1000
const val FOCUS_VERIFY_MAX_FRAMES: Int = 5

/** How long a structural intent waits for the app's copy to catch up with the editor. */
const val APP_COPY_CATCH_UP_TIMEOUT_MS: Long = 1000
const val RECONCILE_MAX_ATTEMPTS: Int = 5

/** How many times a key is re-read and re-decided because input landed after its snapshot. */
const val KEY_DECISION_MAX_ATTEMPTS: Int = 3
const val EDITING_LOCK_MAX_WAIT_MS: Long = 5000

/** Log one line per item. Off by default; flip to true when tracing a burst. */
const val TRACE_PAGE_INPUT: Boolean = false

/**
 * The seq of the last item the executor finished applying. The e2e harness
 * pushes a [QueuedInput.Marker] and waits for this to reach the marker's seq:
 * everything pushed before the marker has been applied (and its calls into
 * CodeMirror posted) by then.
 */
val seqOfTheLastAppliedItem = java.util.concurrent.atomic.AtomicLong(0)

suspend fun runExecutor(executorHandle: ExecutorHandle) {
    var currentTarget: String? = null
    var pending: ExecutorMessage? = null

    while (true) {
        val message = pending ?: run {
            val next = executorHandle.receiveNextMessage()
            if (next == null) {
                Log.e(
                    "PageInputExecutor",
                    "err_msg=page input queue owner is gone, method=runExecutor, " +
                        "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
                )
                return
            }
            next
        }
        pending = null

        when (message) {
            is ExecutorMessage.ApplyThisItem -> {
                val result = applyOneItem(message.item, currentTarget, executorHandle)
                // null means "leave currentTarget as it was", not "clear it".
                // Assigning unconditionally cleared the target after every typed
                // character, so the character after it fell back to the editor
                // its keydown came from — after a split, the block just split.
                if (result.target != null) currentTarget = result.target

                // A structural item's reply was consumed and applied inside
                // awaitStructuralDestination. Anything left here belongs to a
                // non-structural item (a typed character, a pointerdown) and runs
                // now, before the ack. Anything else goes back to the outer loop.
                while (true) {
                    val extra = executorHandle.tryReceiveNextMessage() ?: break
                    if (extra is ExecutorMessage.CaretDestinationForTheItemThatIsInFlight) {
                        currentTarget = applyCaretDestination(extra.destination) ?: currentTarget
                    } else {
                        pending = extra
                        break
                    }
                }

                seqOfTheLastAppliedItem.set(message.item.seq)
                executorHandle.tellTheQueueOwnerTheCurrentItemIsFullyApplied(result.outcome)
            }
            is ExecutorMessage.CaretDestinationForTheItemThatIsInFlight -> {
                currentTarget = applyCaretDestination(message.destination) ?: currentTarget
            }
            is ExecutorMessage.QueueWentIdle -> {
                // Kept on purpose. A letter captured just before a split's caret
                // placement carries the OLD block as its physical editor and can
                // reach the queue after the ack, i.e. after idle. Clearing here sent
                // it back to the block just split (2026-12-13 device bug). The next
                // pointerdown or caret destination replaces the target; a target
                // whose block is gone is ignored by resolveTargetBlockId.
                if (currentTarget != null) {
                    Log.i(
                        "PageInputExecutor",
                        "[page input] queue went idle, keeping current target $currentTarget",
                    )
                }

            }
        }
    }
}

/**
 * What applying one item produced. [target] null means "leave `current_target`
 * as it was"; a non-null value replaces it.
 */
internal data class AppliedItem(val target: String?, val outcome: ItemOutcome)

private suspend fun applyOneItem(
    item: QueuedInput,
    currentTarget: String?,
    executorHandle: ExecutorHandle,
): AppliedItem {
    val started = nowMs()
    val targetAtStart = currentTarget
    val result = when (item) {
        is QueuedInput.PlaceCaret -> {
            when (placeCaretInBlockOnceItsEditorIsReady(item.blockId, item.place)) {
                PlaceCaretResult.Placed ->
                    AppliedItem(item.blockId, ItemOutcome.Finished)
                PlaceCaretResult.TargetEditorNeverBecameReady ->
                    AppliedItem(null, ItemOutcome.FailedAndQueuedInputShouldBeDropped)
            }
        }

        is QueuedInput.ReconcileBlockWithContent ->
            AppliedItem(null, applyReconcile(item.blockId, item.attemptsSoFar))

        is QueuedInput.TypedText -> {
            val blockId = resolveTargetBlockId(currentTarget, item.physicalEditorId)
            if (blockId == null) {
                AppliedItem(null, dropForMissingTarget("typed_text", item.physicalEditorId))
            } else {
                val handle = waitForTargetHandle("typed_text", blockId)
                if (handle == null) {
                    AppliedItem(null, ItemOutcome.FailedAndQueuedInputShouldBeDropped)
                } else {
                    waitWhileEditingIsLocked(handle.blockId)
                    applyTypedTextToTheTargetEditor(handle, item.text)
                    AppliedItem(null, ItemOutcome.Finished)
                }
            }
        }

        is QueuedInput.ReplaceWord -> {
            val blockId = resolveTargetBlockId(currentTarget, item.physicalEditorId)
            if (blockId == null) {
                AppliedItem(null, dropForMissingTarget("replace_word", item.physicalEditorId))
            } else {
                val handle = waitForTargetHandle("replace_word", blockId)
                if (handle == null) {
                    AppliedItem(null, ItemOutcome.FailedAndQueuedInputShouldBeDropped)
                } else {
                    waitWhileEditingIsLocked(handle.blockId)
                    applyReplaceWordToTheTargetEditor(handle, item.targetWord, item.replacement)
                    AppliedItem(null, ItemOutcome.Finished)
                }
            }
        }

        is QueuedInput.UserPointedAtSelection -> {
            val blockId = getEditorHandleByEditorId(item.physicalEditorId)?.blockId
            if (blockId == null) {
                AppliedItem(null, dropForMissingTarget("user_pointed_at_selection", item.physicalEditorId))
            } else if (waitForTargetHandle("user_pointed_at_selection", blockId) == null) {
                AppliedItem(null, ItemOutcome.FailedAndQueuedInputShouldBeDropped)
            } else {
                z.zndroid.markdown_conversion.Cm.setSelection(item.physicalEditorId, item.from, item.to)
                AppliedItem(blockId, ItemOutcome.Finished)
            }
        }

        is QueuedInput.KeyPress -> {
            val blockId = resolveTargetBlockId(currentTarget, item.physicalEditorId)
            if (blockId == null) {
                AppliedItem(null, dropForMissingTarget("key_press", item.physicalEditorId))
            } else {
                val handle = waitForTargetHandle("key_press", blockId)
                if (handle == null) {
                    AppliedItem(null, ItemOutcome.FailedAndQueuedInputShouldBeDropped)
                } else {
                    waitWhileEditingIsLocked(handle.blockId)
                    applyOneKeyPress(handle, item.key, item.modifiers, executorHandle)
                }
            }
        }

        is QueuedInput.EditorReportedText -> {
            val blockId = resolveTargetBlockId(currentTarget, item.physicalEditorId)
            if (blockId == null) {
                AppliedItem(
                    null,
                    dropForMissingTarget("editor_reported_text", item.physicalEditorId),
                )
            } else {
                val handle = waitForTargetHandle("editor_reported_text", blockId)
                if (handle == null) {
                    AppliedItem(null, ItemOutcome.FailedAndQueuedInputShouldBeDropped)
                } else {
                    waitWhileEditingIsLocked(handle.blockId)
                    applyEditorReportedText(handle, item.text, item.caret)
                    AppliedItem(null, ItemOutcome.Finished)
                }
            }
        }

        is QueuedInput.UserPointedAtEditor -> {
            val (blockId, outcome) = applyUserPointedAtEditor(item.physicalEditorId, item.caret)
            AppliedItem(blockId, outcome)
        }

        is QueuedInput.Marker -> AppliedItem(null, ItemOutcome.Finished)
    }

    if (TRACE_PAGE_INPUT) {
        Log.i(
            "PageInputExecutor",
            "[page input] seq=${item.seq} kind=${item.kindName()} " +
                "target_before=$targetAtStart target_after=${result.target} " +
                "physical=${item.physicalEditorIdOrNull()} " +
                "resolved=${item.physicalEditorIdOrNull()?.let { resolveTargetBlockId(targetAtStart, it) }} " +
                "outcome=${result.outcome} ms_since_capture=${nowMs() - started}",
        )
    }
    return result
}

/**
 * The target rule: `currentTarget` when set, otherwise the block that the editor
 * the input physically happened in belongs to. Never a third choice, and never
 * "some other editor that happens to be mounted" — applying input to the wrong
 * block is the bug, not the fallback.
 */
private fun resolveTargetBlockId(currentTarget: String?, physicalEditorId: String): String? {
    if (currentTarget != null &&
        z.zndroid.complex_state.page_input_queue.getEditorHandle(currentTarget) != null
    ) {
        return currentTarget
    }
    return getEditorHandleByEditorId(physicalEditorId)?.blockId
}

/**
 * Wait for that block's editor, then apply. A block that never mounts is a
 * failure: the queue drops the rest and the user is told, rather than the
 * characters landing somewhere they were not typed.
 */
private suspend fun waitForTargetHandle(kind: String, blockId: String): z.zndroid.complex_state.page_input_queue.EditorHandle? {
    val handle = waitForEditorHandle(blockId, EDITOR_READY_TIMEOUT_MS)
    if (handle == null) {
        Log.e(
            "PageInputExecutor",
            "page input executor: block $blockId never registered its editor within " +
                "$EDITOR_READY_TIMEOUT_MS ms while applying $kind",
        )
        z.zndroid.components.GlobalPopupManager.showError(
            "Typing could not be delivered: the block it was meant for never became ready. " +
                "The rest of what you typed in that burst was dropped.",
        )
    }
    return handle
}

private fun dropForMissingTarget(kind: String, physicalEditorId: String): ItemOutcome {
    Log.e(
        "PageInputExecutor",
        "page input executor: $kind for editor $physicalEditorId has no reachable block; " +
            "dropping it and everything queued behind it",
    )
    z.zndroid.components.GlobalPopupManager.showError(
        "Typing could not be delivered: the block it was typed in is gone. " +
            "The rest of what you typed in that burst was dropped.",
    )
    return ItemOutcome.FailedAndQueuedInputShouldBeDropped
}