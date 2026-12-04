package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.EditorHandle

/**
 * Apply one typed character to its target editor, and do not report it finished
 * until the editor actually holds it.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/page_input_executor/apply_typed_text_to_the_target_editor.rs,
 * with one Android-only addition.
 *
 * Target rule: the item applies to `current_target` when that is set, otherwise
 * to the editor the character physically happened in. A character is never
 * applied to a block the queue did not choose.
 *
 * The Android-only addition: `Cm.insertTextAtSelection` only POSTS the change and
 * returns, so the character is not in the editor yet when the call returns. If
 * the item were acked there, the next item would take its snapshot against text
 * that does not include this character — the same "input arrives before what it
 * applies to exists" failure, one level down. So the inserted text is read back
 * and the item is only finished once the editor contains it.
 *
 * The read-back is ordered after the insert because both go through the same
 * WebView's message queue. A read-back that never matches is logged and the item
 * still finishes: refusing to advance the queue would freeze typing entirely,
 * and the change event will carry the text either way.
 *
 * A typed character still has to land somewhere even if the app's copy of the
 * text disagrees with the editor, so it is inserted at the editor's own selection
 * and a warning names the block. That is the only place the reconcile rule and
 * the capture rule can disagree, and the editor wins.
 */
suspend fun applyTypedTextToTheTargetEditor(handle: EditorHandle, text: String) {
    if (handle.appText() != handle.lastTextReportedByEditor()) {
        Log.w(
            "PageInputExecutor",
            "page input executor: block ${handle.blockId} had unreported text before " +
                "typed_text; the editor's text wins and the character is applied to it",
        )
    }

    val before = handle.currentText()
    val selection = handle.selection()
    if (before == null || selection == null) {
        Log.e(
            "PageInputExecutor",
            "err_msg=block ${handle.blockId} could not be read before inserting typed text, " +
                "method=applyTypedTextToTheTargetEditor, " +
                "file=page_input_executor/ApplyTypedTextToTheTargetEditor.kt",
        )
        // Still post it: the character was typed and dropping it silently is worse
        // than applying it to whatever the editor holds now.
        handle.insertTextAtSelection(text)
        return
    }

    if (TRACE_PAGE_INPUT) {
        Log.i(
            "PageInputExecutor",
            "[page input] inserting \"$text\" into editor ${handle.editorId} " +
                "(block ${handle.blockId})",
        )
    }

    handle.insertTextAtSelection(text)

    val (anchor, head) = selection
    val lo = minOf(anchor, head).coerceIn(0, before.length)
    val hi = maxOf(anchor, head).coerceIn(0, before.length)
    val expected = before.substring(0, lo) + text + before.substring(hi)

    // `applyChanges` is not needed here: the insert replaces the selection with
    // `text`, and CodeMirror reports the resulting document through `getText`.
    val after = handle.currentText()
    if (after != expected) {
        Log.w(
            "PageInputExecutor",
            "page input executor: block ${handle.blockId} held \"${after}\" right after " +
                "inserting \"$text\", expected \"$expected\"; the change event will settle it",
        )
    }
}