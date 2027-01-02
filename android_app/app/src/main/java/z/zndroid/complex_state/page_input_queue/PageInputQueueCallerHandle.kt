package z.zndroid.complex_state.page_input_queue

import kotlinx.coroutines.channels.Channel

/**
 * `CallerHandle`: what every caller of the page input queue carries. Cheap to
 * pass around, holds one channel and nothing else.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/page_input_queue_caller_handle.rs.
 *
 * Callers only ever say "here is a thing the user did" or "put the caret here".
 * They never see the queue, the owner, or the executor. What the handle does
 * with the message is entirely below their awareness.
 *
 * The [pushPlaceCaret] / [pushStayWhereYouAre] pair is the structural reply
 * path. A structural callback (onEnter, onArrow, ...) ends with exactly one of
 * them; the queue owner forwards it straight to the executor as the answer to
 * the item that is currently in flight, so it is never queued behind the typed
 * characters that follow it.
 *
 * Every push stamps a `seq` and a capture time. They exist so a trace line can
 * say "item 412 typed_text took 87ms", which is the only way to tell an item
 * that was slow from one that was applied to the wrong target.
 */
class CallerHandle(
    private val txGiveInputToTheQueueOwnerSoTheExecutorAppliesItInOrder:
        Channel<InputToTheQueueOwner>,
) {
    private val nextSeq = java.util.concurrent.atomic.AtomicLong(1)

    private fun seq(): Long = nextSeq.getAndIncrement()

    fun pushTypedText(physicalEditorId: String, text: String) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.TypedText(seq(), nowMs(), physicalEditorId, text)
            )
        )
    }

    fun pushReplaceWord(physicalEditorId: String, targetWord: String, replacement: String) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.ReplaceWord(seq(), nowMs(), physicalEditorId, targetWord, replacement)
            )
        )
    }

    fun pushUserPointedAtSelection(physicalEditorId: String, from: Int, to: Int) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.UserPointedAtSelection(seq(), nowMs(), physicalEditorId, from, to)
            )
        )
    }

    fun pushKeyPress(physicalEditorId: String, key: String, modifiers: KeyModifiers) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.KeyPress(seq(), nowMs(), physicalEditorId, key, modifiers)
            )
        )
    }

    fun pushUserPointedAtEditor(physicalEditorId: String, caret: CaretPlace) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.UserPointedAtEditor(seq(), nowMs(), physicalEditorId, caret)
            )
        )
    }

    /** See [QueuedInput.Marker]. Returns the marker's seq for the caller to wait on. */
    fun pushMarkerAndReturnItsSeq(blockId: String): Long {
        val seq = seq()
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.Marker(seq, nowMs(), blockId)
            )
        )
        return seq
    }

    fun pushEditorReportedText(physicalEditorId: String, text: String, caret: Int) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.EditorReportedText(seq(), nowMs(), physicalEditorId, text, caret)
            )
        )
    }

    fun pushPlaceCaret(blockId: String, place: CaretPlace) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.PlaceCaret(seq(), nowMs(), blockId, place)
            )
        )
    }

    /** "No caret change" — the structural callback's other legal ending. */
    fun pushStayWhereYouAre() {
        send(InputToTheQueueOwner.StayWhereYouAre)
    }

    fun pushReconcileBlockWithContent(blockId: String, attemptsSoFar: Int) {
        send(
            InputToTheQueueOwner.Input(
                QueuedInput.ReconcileBlockWithContent(seq(), nowMs(), blockId, attemptsSoFar)
            )
        )
    }

    private fun send(message: InputToTheQueueOwner) {
        val result = txGiveInputToTheQueueOwnerSoTheExecutorAppliesItInOrder.trySend(message)
        if (result.isFailure) {
            android.util.Log.e(
                "PageInputQueue",
                "err_msg=page input queue owner is gone, method=send, " +
                    "file=complex_state/page_input_queue/PageInputQueueCallerHandle.kt",
                result.exceptionOrNull(),
            )
        }
    }
}
