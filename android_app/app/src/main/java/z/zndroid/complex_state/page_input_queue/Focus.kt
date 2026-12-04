package z.zndroid.complex_state.page_input_queue

/**
 * Caller pov: ask for a caret in a block.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/focus.rs.
 * Replaces every write to `PageSession.pendingFocus`.
 *
 * These only push a [QueuedInput.PlaceCaret] through the page input queue's
 * caller handle. The queue owner forwards it to the executor as the caret
 * destination of the item currently in flight, or (when nothing is in flight)
 * queues it as a normal item. [stay] is the "no caret change" answer.
 *
 * Every structural callback has to end with exactly one of these. A forgotten
 * path leaves the executor waiting for a destination until
 * [z.zndroid.page_input_executor.STRUCTURAL_DESTINATION_TIMEOUT_MS] and accounts
 * for a real freeze of input.
 */

/**
 * Returns where the caret was asked to go, or null when the queue is not
 * initialized. The return value is for callers that cannot observe a caret (a
 * headless session, a dev check); the queue is the thing that actually places it.
 */
fun focusAtEnd(blockId: String): CaretDestination.PlaceCaretAt? = push(blockId, CaretPlace.End)

fun focusAtStart(blockId: String): CaretDestination.PlaceCaretAt? = push(blockId, CaretPlace.Start)

/** [utf16Pos] is a UTF-16 code unit offset, which is what the editor uses. */
fun focusAtPos(blockId: String, utf16Pos: Int): CaretDestination.PlaceCaretAt? =
    push(blockId, CaretPlace.At(utf16Pos))

/** "Leave the caret where it is." The other legal ending for a structural callback. */
fun focusStay() {
    val handle = plexgetPageInputQueueCallerHandle()
    if (handle == null) {
        android.util.Log.e(
            "PageInputQueue",
            "err_msg=page input queue is not initialized, method=focusStay, " +
                "file=complex_state/page_input_queue/Focus.kt",
        )
        return
    }
    handle.pushStayWhereYouAre()
}

private fun push(blockId: String, place: CaretPlace): CaretDestination.PlaceCaretAt? {
    val handle = plexgetPageInputQueueCallerHandle()
    if (handle == null) {
        android.util.Log.e(
            "PageInputQueue",
            "err_msg=page input queue is not initialized, method=push, " +
                "file=complex_state/page_input_queue/Focus.kt",
        )
        return null
    }
    handle.pushPlaceCaret(blockId, place)
    return CaretDestination.PlaceCaretAt(blockId, place)
}
