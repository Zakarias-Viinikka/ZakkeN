package z.zndroid.complex_state.page_input_queue

/**
 * Data types the page input queue passes around. No logic.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/queued_input.rs.
 * Same item set, same target rule, same reconcile rule; see that file for the
 * rules written platform-neutrally.
 *
 * [QueuedInput] is one captured piece of user intent (typed character, key,
 * pointer down, a word the soft keyboard committed) or one instruction to the
 * executor (place the caret, push the app's text into an editor). Each carries
 * a `seq` and the time it was captured, so a trace line can name the item and
 * say how long it waited.
 *
 * Offsets in [CaretPlace.At] are UTF-16 code units, always. CodeMirror uses
 * UTF-16; Kotlin's `String.length` is also UTF-16, so that lines up, but byte
 * or code-point offsets from Rust must never reach a caret position.
 */

/** Millisecond timestamp for tracing. */
fun nowMs(): Long = System.currentTimeMillis()

sealed class CaretPlace {
    object Start : CaretPlace()
    object End : CaretPlace()

    /** UTF-16 code unit offset. */
    data class At(val utf16Pos: Int) : CaretPlace()
}

/**
 * Where the caret should end up after a structural intent. Sent by the item the
 * executor is currently applying, through the caller handle's `pushPlaceCaret` /
 * `pushStayWhereYouAre`. The queue owner forwards it to the executor as
 * [ExecutorMessage.CaretDestinationForTheItemThatIsInFlight] while the executor
 * is busy; it never lands in the queue itself.
 */
sealed class CaretDestination {
    data class PlaceCaretAt(val blockId: String, val place: CaretPlace) : CaretDestination()
    object StayWhereYouAre : CaretDestination()
}

data class KeyModifiers(
    val shift: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val meta: Boolean = false,
)

sealed class QueuedInput {
    abstract val seq: Long
    abstract val capturedAt: Long

    /** A printable character typed into a specific editor. */
    data class TypedText(
        override val seq: Long,
        override val capturedAt: Long,
        val physicalEditorId: String,
        val text: String,
    ) : QueuedInput()

    /** A whitelisted key press (Enter, Backspace, Delete, arrows, Home, End). */
    data class KeyPress(
        override val seq: Long,
        override val capturedAt: Long,
        val physicalEditorId: String,
        val key: String,
        val modifiers: KeyModifiers,
    ) : QueuedInput()

    /** A popup action: sets `current_target` and selects [from]..[to] there. */
    data class UserPointedAtSelection(
        override val seq: Long,
        override val capturedAt: Long,
        val physicalEditorId: String,
        val from: Int,
        val to: Int,
    ) : QueuedInput()

    /** A tap on a block: sets `current_target` and puts the app's caret at [caret]. */
    data class UserPointedAtEditor(
        override val seq: Long,
        override val capturedAt: Long,
        val physicalEditorId: String,
        val caret: CaretPlace,
    ) : QueuedInput()

    /**
     * Does nothing and has no target. Exists only to give the e2e harness a seq
     * it can wait for: the executor records the seq of the last item it
     * applied, so a marker's seq being reached means everything pushed before
     * it has been applied and posted to the WebView.
     */
    data class Marker(
        override val seq: Long,
        override val capturedAt: Long,
        val blockId: String,
    ) : QueuedInput()

    /**
     * The editor committed text on its own (IME composition on a soft
     * keyboard). The text is ALREADY in the editor, so this is a report FROM
     * the editor, not a command to it: the executor writes the app's copy from
     * it and never inserts anything.
     *
     * Its opposite number is [ReconcileBlockWithContent], which carries the
     * app's text into the editor. Same two texts, opposite direction. Keeping
     * them separate is what stops a committed word from being inserted twice.
     *
     * On Android the same transaction also fires an ordinary `changes` event,
     * so this item does not carry the word alone: what it is for is the "last
     * text reported by the editor" mark, which is what stops the reconcile rule
     * pushing stale text back into an editor that has moved ahead.
     */
    data class EditorReportedText(
        override val seq: Long,
        override val capturedAt: Long,
        val physicalEditorId: String,
        val text: String,
        /** UTF-16 offset of the caret after the commit. */
        val caret: Int,
    ) : QueuedInput()

    /** An instruction to the executor: put the caret somewhere. */
    data class PlaceCaret(
        override val seq: Long,
        override val capturedAt: Long,
        val blockId: String,
        val place: CaretPlace,
    ) : QueuedInput()

    /** Push the app's copy of the text into the block's editor, if the reconcile rule allows it. */
    data class ReconcileBlockWithContent(
        override val seq: Long,
        override val capturedAt: Long,
        val blockId: String,
        val attemptsSoFar: Int,
    ) : QueuedInput()

    /** Replace a target word at the current caret/selection with [replacement]. */
    data class ReplaceWord(
        override val seq: Long,
        override val capturedAt: Long,
        val physicalEditorId: String,
        val targetWord: String,
        val replacement: String,
    ) : QueuedInput()

    /** The editor the input physically happened in, for items that have one. */
    fun physicalEditorIdOrNull(): String? = when (this) {
        is TypedText -> physicalEditorId
        is KeyPress -> physicalEditorId
        is UserPointedAtSelection -> physicalEditorId
        is UserPointedAtEditor -> physicalEditorId
        is EditorReportedText -> physicalEditorId
        is Marker -> blockId
        is PlaceCaret -> null
        is ReconcileBlockWithContent -> null
        is ReplaceWord -> physicalEditorId
    }

    /** Short name for trace lines. */
    fun kindName(): String = when (this) {
        is TypedText -> "typed_text"
        is KeyPress -> "key_press"
        is UserPointedAtSelection -> "user_pointed_at_selection"
        is UserPointedAtEditor -> "user_pointed_at_editor"
        is EditorReportedText -> "editor_reported_text"
        is Marker -> "marker"
        is PlaceCaret -> "place_caret"
        is ReconcileBlockWithContent -> "reconcile_block_with_content"
        is ReplaceWord -> "replace_word"
    }
}

/**
 * Everything the caller handle can send to the owner. [StayWhereYouAre] has no
 * [QueuedInput] form on purpose: it is only ever a reply to an item that is
 * already in flight, and while idle there is nothing for it to reply to.
 */
sealed class InputToTheQueueOwner {
    data class Input(val item: QueuedInput) : InputToTheQueueOwner()
    object StayWhereYouAre : InputToTheQueueOwner()
}

/**
 * What the queue owner tells the executor. The other direction (the executor
 * saying an item is done) is a separate channel on the executor handle; it never
 * travels back through this class.
 */
sealed class ExecutorMessage {
    data class ApplyThisItem(val item: QueuedInput) : ExecutorMessage()

    /**
     * Forwarded from the owner while an item is in flight. [QueuedInput.PlaceCaret]
     * and [InputToTheQueueOwner.StayWhereYouAre] arrive here from `focus::*` and
     * by-pass the queue, so a structural item's caret destination is not queued
     * behind the typed characters that follow it.
     */
    data class CaretDestinationForTheItemThatIsInFlight(val destination: CaretDestination) :
        ExecutorMessage()

    /** Nothing in flight and nothing queued. The executor clears `current_target`. */
    object QueueWentIdle : ExecutorMessage()
}

/** The executor's ack. */
sealed class ItemOutcome {
    object Finished : ItemOutcome()

    /**
     * The target block's editor never became reachable. The owner clears the
     * queue and logs the count.
     */
    object FailedAndQueuedInputShouldBeDropped : ItemOutcome()
}
