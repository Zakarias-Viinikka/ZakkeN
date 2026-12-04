package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.EditorHandle

/**
 * Apply one `editor_reported_text` item: the editor committed a word on its own
 * (soft-keyboard composition) and the text is ALREADY in the editor.
 *
 * It inserts nothing and writes nothing. It is a TRACE, and on Android that is
 * the whole of it.
 *
 * Why it writes nothing here, unlike web's `apply_editor_reported_text`: web
 * writes the app's mirror and the mark from the report because on web the report
 * and the ordinary `changes` event for the same transaction are two views of one
 * synchronous update, and whichever lands second is a no-op. On Android they are
 * two separate messages across the JS/Kotlin boundary, and the report arrives
 * first. If the report moved the "last text reported by the editor" mark, the
 * `changes` handler would then read that mark as its base, compare it against an
 * app copy the change has not been applied to yet, and drop the change as stale —
 * which is the `helol` failure this whole queue exists to remove, reintroduced by
 * the fix.
 *
 * So on Android the mark and the app's copy have exactly one writer,
 * `handleChanges`, fed by the `changes` event that always follows this report.
 * The item is kept because it says in the trace that a composed word landed, with
 * the caret, and because web needs the same item set.
 */
fun applyEditorReportedText(handle: EditorHandle, text: String, caret: Int) {
    if (TRACE_PAGE_INPUT) {
        Log.i(
            "PageInputExecutor",
            "[page input] editor reported ${text.length} chars in block " +
                "${handle.blockId} with caret $caret; the change event owns the copy",
        )
    }
}