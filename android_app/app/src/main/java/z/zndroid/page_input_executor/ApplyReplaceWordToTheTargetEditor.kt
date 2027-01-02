package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.EditorHandle
import kotlin.math.max
import kotlin.math.min

/**
 * Apply one word replacement to its target editor.
 *
 * Validates the word at the current caret/selection against [targetWord].
 * If it matches, replaces it with [replacement], absorbing an existing trailing
 * space if present or appending one if not, and places the caret after the space.
 * If the word does not match (the user typed or moved caret after suggestion was shown),
 * it aborts safely without corrupting text.
 */
suspend fun applyReplaceWordToTheTargetEditor(
    handle: EditorHandle,
    targetWord: String,
    replacement: String,
) {
    reconcileBeforeInput(handle, "replace_word")

    val snapshot = handle.fullSnapshot()
    if (snapshot == null) {
        Log.e(
            "PageInputExecutor",
            "err_msg=block ${handle.blockId} never answered with a snapshot before replace_word, " +
                "method=applyReplaceWordToTheTargetEditor, " +
                "file=page_input_executor/ApplyReplaceWordToTheTargetEditor.kt",
        )
        return
    }

    val text = snapshot.text
    val docLen = text.length

    val (start, end) = if (snapshot.anchor != snapshot.head) {
        min(snapshot.anchor, snapshot.head).coerceIn(0, docLen) to
            max(snapshot.anchor, snapshot.head).coerceIn(0, docLen)
    } else {
        val cursor = snapshot.head.coerceIn(0, docLen)
        var s = cursor
        while (s > 0 && isWordChar(text[s - 1])) {
            s--
        }
        var e = cursor
        while (e < docLen && isWordChar(text[e])) {
            e++
        }
        s to e
    }

    if (start >= end) {
        Log.w(
            "PageInputExecutor",
            "replace_word on block ${handle.blockId} skipped: no word found at cursor " +
                "(head=${snapshot.head}, textLen=$docLen)",
        )
        return
    }

    val currentWord = text.substring(start, end)
    if (currentWord != targetWord) {
        Log.w(
            "PageInputExecutor",
            "replace_word on block ${handle.blockId} skipped: current word \"$currentWord\" " +
                "does not match expected target word \"$targetWord\"",
        )
        return
    }

    val hasTrailingSpace = end < docLen && text[end] == ' '
    val replaceTo = if (hasTrailingSpace) end + 1 else end
    val replacementText = if (replacement.endsWith(" ")) replacement else "$replacement "

    if (TRACE_PAGE_INPUT) {
        Log.i(
            "PageInputExecutor",
            "[page input] replacing \"$currentWord\" at $start..$replaceTo with \"$replacementText\" " +
                "in editor ${handle.editorId} (block ${handle.blockId})",
        )
    }

    handle.replaceRange(start, replaceTo, replacementText)
}

private fun isWordChar(char: Char): Boolean = char.isLetterOrDigit() || char == '_'
