package z.zndroid.page_input_executor

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import z.zndroid.complex_state.page_input_queue.CaretDestination
import z.zndroid.complex_state.page_input_queue.EditorHandle.AppCopyCatchUp
import z.zndroid.complex_state.page_input_queue.ExecutorHandle
import z.zndroid.complex_state.page_input_queue.ExecutorMessage
import z.zndroid.complex_state.page_input_queue.ItemOutcome
import z.zndroid.complex_state.page_input_queue.KeyModifiers
import z.zndroid.complex_state.page_input_queue.nowMs

/**
 * Apply one key press: snapshot, then decide against that snapshot.
 *
 * Order is the whole point of this function. `decide` is never called at capture
 * time, because the state it acts on is the state the key will land in.
 */
internal suspend fun applyOneKeyPress(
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
                "file=page_input_executor/ApplyOneKeyPressSnapshotDecideAndRunIntent.kt",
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
                                "file=page_input_executor/ApplyOneKeyPressSnapshotDecideAndRunIntent.kt",
                        )
                    }
                    AppCopyCatchUp.TimedOut -> Log.e(
                        "PageInputExecutor",
                        "err_msg=block ${handle.blockId} app copy ${handle.appText()} never caught " +
                            "up with editor text $editorText within " +
                            "$APP_COPY_CATCH_UP_TIMEOUT_MS ms before $intent, " +
                            "method=applyOneKeyPress, " +
                            "file=page_input_executor/ApplyOneKeyPressSnapshotDecideAndRunIntent.kt",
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
                            "file=page_input_executor/ApplyOneKeyPressSnapshotDecideAndRunIntent.kt",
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
internal suspend fun applyCaretDestination(destination: CaretDestination): String? =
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
