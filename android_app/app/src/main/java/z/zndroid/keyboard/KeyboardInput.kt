package z.zndroid.keyboard

import z.zndroid.complex_state.page_input_queue.KeyModifiers
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle

/** What the keyboard says happened. It never edits text itself. */
sealed interface KeyboardInput {
    data class TypedText(val text: String) : KeyboardInput
    data class KeyPress(val key: PressedKey) : KeyboardInput
    data class ReplaceWord(val targetWord: String, val replacement: String) : KeyboardInput
}

enum class PressedKey { Enter, Backspace, Delete }

/**
 * The one door from a key to the page input queue: a finger on [Keyboard] and
 * the e2e `type`/`key` steps both call this. It only pushes at the queue; the
 * executor applies it in order.
 */
fun sendKeyboardInput(blockId: String, input: KeyboardInput) {
    val caller = plexgetPageInputQueueCallerHandle()
    if (caller == null) {
        android.util.Log.e(
            "Keyboard",
            "err_msg=page input queue is not initialized, so a key for block $blockId " +
                "was dropped, method=sendKeyboardInput, file=keyboard/KeyboardInput.kt",
        )
        return
    }
    when (input) {
        is KeyboardInput.TypedText -> caller.pushTypedText(blockId, input.text)
        is KeyboardInput.KeyPress -> caller.pushKeyPress(blockId, input.key.name, KeyModifiers())
        is KeyboardInput.ReplaceWord -> caller.pushReplaceWord(blockId, input.targetWord, input.replacement)
    }
}