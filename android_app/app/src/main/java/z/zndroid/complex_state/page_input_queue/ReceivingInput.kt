package z.zndroid.complex_state.page_input_queue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Which block the in-app keyboard is receiving input for, or null when it is
 * down.
 *
 * Android-only. ONE flag decides both "which block receives" and "the keyboard
 * panel is up" ([isVisible]); they are the same question.
 *
 * What turns it on: a tap on a block (cm.kt, when editor_host.html's click
 * classifier reports `tap`) and a structural caret placement (split, merge,
 * arrows, fresh-page focus). A tap outside every block turns it off; a tap on
 * an already selected block keeps it on. A long press on a word moves it only
 * while the keyboard is up; dragging never changes it.
 *
 * Compose state, so the panel follows it. Reads and writes come from the JS
 * bridge thread and the executor's coroutine; snapshot state accepts writes
 * from any thread.
 *
 * Web has no equivalent: one page, one focus owner, and the browser raises its
 * own keyboard.
 */
object ReceivingInput {
    private var block by mutableStateOf<String?>(null)

    /** The keyboard panel's visibility: on exactly while [current] is non-null. */
    val isVisible: Boolean get() = block != null

    /** The block the keyboard is receiving for, or null. */
    fun current(): String? = block

    fun turnOn(blockId: String) {
        block = blockId
    }

    fun turnOff() {
        block = null
    }
}