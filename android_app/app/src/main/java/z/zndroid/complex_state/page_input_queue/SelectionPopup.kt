package z.zndroid.complex_state.page_input_queue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The app's word/selection state for the popup with Copy, Cut and Select all.
 *
 * Set when a long press selects a word (the page sets the CodeMirror selection
 * and cm.kt reports it here); cleared by any tap or by a popup action. The
 * Compose side reads [selection] and draws the popup; what copy and cut do is
 * in the ViewPage, not here.
 */
data class AppSelection(val blockId: String, val from: Int, val to: Int)

object SelectionPopup {
    var selection by mutableStateOf<AppSelection?>(null)
        private set

    fun show(blockId: String, from: Int, to: Int) {
        selection = AppSelection(blockId, from, to)
    }

    fun update(from: Int, to: Int) {
        val current = selection ?: return
        selection = AppSelection(current.blockId, from, to)
    }

    fun hide() {
        selection = null
    }
}
