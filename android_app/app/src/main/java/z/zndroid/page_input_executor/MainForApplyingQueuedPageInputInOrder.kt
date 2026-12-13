package z.zndroid.page_input_executor

import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import z.zndroid.complex_state.plexgetEditingLockedUntracked
import z.zndroid.complex_state.page_input_queue.CaretDestination
import z.zndroid.complex_state.page_input_queue.EditorHandle.AppCopyCatchUp
import z.zndroid.complex_state.page_input_queue.ExecutorHandle
import z.zndroid.complex_state.page_input_queue.ExecutorMessage
import z.zndroid.complex_state.page_input_queue.ItemOutcome
import z.zndroid.complex_state.page_input_queue.KeyModifiers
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
private data class AppliedItem(val target: String?, val outcome: ItemOutcome)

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
            val (blockId, outcome) = applyUserPointedAtEditor(item.physicalEditorId)
            AppliedItem(blockId, outcome)
        }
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

/**
 * The structural item is not finished until its caret destination arrives.
 * A timeout counts as "stay" and logs the block and intent, because a structural
 * action that never says where the caret goes would stall the queue.
 */
private suspend fun awaitStructuralDestination(
    executorHandle: ExecutorHandle,
    blockId: String,
    intent: z.zndroid.markdown_conversion.Intent,
): CaretDestination? {
    val destination = withTimeoutOrNull(STRUCTURAL_DESTINATION_TIMEOUT_MS) {
        while (true) {
            when (val next = executorHandle.receiveNextMessage()) {
                is ExecutorMessage.CaretDestinationForTheItemThatIsInFlight -> return@withTimeoutOrNull next.destination
                is ExecutorMessage.ApplyThisItem -> Log.w(
                    "PageInputExecutor",
                    "page input executor: unexpected item while waiting for the destination of " +
                        "$intent on block $blockId; ignoring it",
                )
                is ExecutorMessage.QueueWentIdle -> Log.w(
                    "PageInputExecutor",
                    "page input executor: queue went idle while waiting for the destination of " +
                        "$intent on block $blockId",
                )
                null -> {
                    Log.e(
                        "PageInputExecutor",
                        "err_msg=queue owner is gone while waiting for a caret destination, " +
                            "method=awaitStructuralDestination, " +
                            "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
                    )
                    return@withTimeoutOrNull null
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }
    if (destination == null) {
        Log.w(
            "PageInputExecutor",
            "page input executor: block $blockId did not answer with a caret destination for " +
                "$intent within $STRUCTURAL_DESTINATION_TIMEOUT_MS ms; leaving the caret where it is",
        )
    }
    return destination
}

/** Places a caret destination and reports which block it landed in, or null if it did not. */
private suspend fun applyCaretDestination(destination: CaretDestination): String? =
    when (destination) {
        is CaretDestination.PlaceCaretAt ->
            if (placeCaretInBlockOnceItsEditorIsReady(destination.blockId, destination.place) ==
                PlaceCaretResult.Placed
            ) {
                destination.blockId
            } else {
                null
            }
        is CaretDestination.StayWhereYouAre -> null
    }

/**
 * Apply one key press: snapshot, then decide against that snapshot.
 *
 * Order is the whole point of this function. `decide` is never called at capture
 * time, because the state it acts on is the state the key will land in.
 */
private suspend fun applyOneKeyPress(
    handle: z.zndroid.complex_state.page_input_queue.EditorHandle,
    key: String,
    modifiers: KeyModifiers,
    executorHandle: ExecutorHandle,
    attempt: Int = 0,
): AppliedItem {
    reconcileBeforeInput(handle, "key_press")
    val readAt = nowMs()
    val snapshot = handle.fullSnapshot()
    if (snapshot == null) {
        Log.e(
            "PageInputExecutor",
            "err_msg=block ${handle.blockId} never answered with a snapshot before a key press, " +
                "method=applyOneKeyPress, " +
                "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
        )
        return AppliedItem(null, ItemOutcome.Finished)
    }

    // A local suspend function, not a lambda: a plain lambda cannot call a
    // suspend function, and `replayKey` suspends because its answer comes back
    // through the bridge.
    suspend fun replay() {
        handle.replayKey(key, modifiers)
    }

    // The autocomplete popup keeps its own keys.
    if (key == "Enter" || key == "ArrowUp" || key == "ArrowDown") {
        if (snapshot.completionOpen) {
            replay()
            return AppliedItem(null, ItemOutcome.Finished)
        }
    }

    // The decision is made from `snapshot` alone: its text, cursor and length
    // came out of one evaluation in the page, so they describe one document.
    if (key == "Enter") {
        Log.i(
            "PageInputExecutor",
            "enter decision block=${handle.blockId} attempt=$attempt anchor=${snapshot.anchor} " +
                "head=${snapshot.head} docLen=${snapshot.docLen} " +
                "textLen=${snapshot.text.length} ranges=${snapshot.ranges} " +
                "appLen=${handle.appText().length} readMs=${nowMs() - readAt}",
        )
    }

    val decision = z.zndroid.markdown_conversion.decide(
        key = key,
        anchor = snapshot.anchor,
        head = snapshot.head,
        docLen = snapshot.docLen,
        ranges = snapshot.ranges,
        isTitle = handle.isTitle,
        text = { snapshot.text },
    )

    if (decision == null) {
        replay()
        return AppliedItem(null, ItemOutcome.Finished)
    }

    return when (val intent = decision.intent) {
        // Not consumed, so CodeMirror inserts the newline itself. Web sets a
        // `was_enter` flag around the replay so the resulting edit carries it;
        // Android's `session.onInput` has no such flag, so there is nothing to
        // set here.
        is z.zndroid.markdown_conversion.Intent.EnterWithoutSplit -> {
            replay()
            AppliedItem(null, ItemOutcome.Finished)
        }
        else -> {
            // The block may unmount between the lookup and this call.
            if (!handle.isStillRegistered()) {
                Log.w(
                    "PageInputExecutor",
                    "page input executor: block ${handle.blockId} unmounted before its intent " +
                        "could run; dropping the intent",
                )
                return AppliedItem(null, ItemOutcome.Finished)
            }
            // Split and merge read the app's copy of this block's text, and the
            // `changes` events for the characters just applied may still be
            // crossing from the WebView's thread to Main. Web has no gap here
            // (its events are handled before the next item starts), so Android
            // waits until the app's copy equals what the editor holds. The
            // editor read is ordered after every insert, so it is the final text.
            if (intent is z.zndroid.markdown_conversion.Intent.Split ||
                intent is z.zndroid.markdown_conversion.Intent.MergeUp
            ) {
                val editorText = snapshot.text
                when (handle.waitForAppCopyToCatchUpTo(editorText, APP_COPY_CATCH_UP_TIMEOUT_MS)) {
                    AppCopyCatchUp.Equal -> {}
                    AppCopyCatchUp.AppIsLonger -> {
                        // More input landed after this snapshot, so the decision
                        // was made against a document that has since moved. Read
                        // again and decide again; nothing has been applied yet.
                        if (attempt < KEY_DECISION_MAX_ATTEMPTS) {
                            Log.w(
                                "PageInputExecutor",
                                "page input executor: block ${handle.blockId} moved past its " +
                                    "snapshot before $intent (attempt $attempt); re-deciding",
                            )
                            return applyOneKeyPress(
                                handle, key, modifiers, executorHandle, attempt + 1,
                            )
                        }
                        Log.e(
                            "PageInputExecutor",
                            "err_msg=block ${handle.blockId} kept moving past its snapshot for " +
                                "$KEY_DECISION_MAX_ATTEMPTS attempts before $intent; applying " +
                                "the last decision, method=applyOneKeyPress, " +
                                "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
                        )
                    }
                    AppCopyCatchUp.TimedOut -> Log.e(
                        "PageInputExecutor",
                        "err_msg=block ${handle.blockId} app copy ${handle.appText()} never caught " +
                            "up with editor text $editorText within " +
                            "$APP_COPY_CATCH_UP_TIMEOUT_MS ms before $intent, " +
                            "method=applyOneKeyPress, " +
                            "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
                    )
                }
            }
            handle.runIntent(intent)
            // The item is not finished until its caret destination is placed or
            // it says stay. Everything queued behind it waits.
            val destination = awaitStructuralDestination(executorHandle, handle.blockId, intent)
            if (destination == null) {
                AppliedItem(handle.blockId, ItemOutcome.Finished)
            } else {
                // Web sets current_target to the key's block before running the
                // intent, and keeps it if the placement fails or the answer is stay.
                AppliedItem(applyCaretDestination(destination) ?: handle.blockId, ItemOutcome.Finished)
            }
        }
    }
}

/**
 * Reconcile, re-queueing while the editor is ahead, up to
 * [RECONCILE_MAX_ATTEMPTS]. After that the editor wins: the app's copy and the
 * mark are both set from the editor's text and the giving-up is logged loudly,
 * because otherwise the app and the editor stay diverged forever.
 */
private suspend fun applyReconcile(blockId: String, attemptsSoFar: Int): ItemOutcome {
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
                            "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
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
                            "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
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
                "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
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
                    "file=page_input_executor/MainForApplyingQueuedPageInputInOrder.kt",
            )
            return
        }
        delay(16)
    }
}
