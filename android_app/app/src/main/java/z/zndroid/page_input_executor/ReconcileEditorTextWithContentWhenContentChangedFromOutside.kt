package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.EditorHandle

/**
 * The one-way reconcile rule. This is the ONLY way the app's text enters an
 * editor.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/page_input_executor/reconcile_editor_text_with_content_when_content_changed_from_outside.rs.
 *
 * Push the app's copy into the editor only if BOTH hold:
 *   1. appText != lastTextReportedByEditor
 *      (someone outside the editor changed the app's copy), and
 *   2. the editor's current text == lastTextReportedByEditor
 *      (the editor has not moved ahead on its own).
 *
 * If the editor is ahead — a native change such as IME composition that has not
 * been reported yet — do not overwrite it. Typed characters cannot be recovered;
 * remote text can. After a push, the "last reported" mark becomes the pushed
 * text, so the change event the push would have produced is not mistaken for a
 * user edit.
 *
 * Android difference from web, and the reason this is suspending: web reads the
 * editor's text and writes it in the same turn. Android's read goes through a
 * callback, so the check and the write are separated by an await. The editor can
 * move in that gap, which is exactly why the caller re-queues on
 * [ReconcileOutcome.EditorIsAhead] instead of assuming a single check settled it.
 */
sealed class ReconcileOutcome {
    /** The app's copy already equals the last reported text: nothing to do. */
    object AlreadyInSync : ReconcileOutcome()

    /** The app's text was pushed into the editor. */
    object Pushed : ReconcileOutcome()

    /** The editor has unreported text of its own. The caller re-queues. */
    object EditorIsAhead : ReconcileOutcome()

    /** The bridge could not answer, so nothing was written. */
    object Failed : ReconcileOutcome()
}

suspend fun reconcileEditorTextWithContentWhenContentChangedFromOutside(
    handle: EditorHandle,
): ReconcileOutcome {
    val appText = handle.appText()
    val lastReported = handle.lastTextReportedByEditor()
    if (appText == lastReported) return ReconcileOutcome.AlreadyInSync

    val editorText = handle.currentText()
    if (editorText == null) {
        Log.e(
            "PageInputExecutor",
            "err_msg=block ${handle.blockId} never answered with its text during a reconcile, " +
                "method=reconcileEditorTextWithContentWhenContentChangedFromOutside, " +
                "file=page_input_executor/" +
                "ReconcileEditorTextWithContentWhenContentChangedFromOutside.kt",
        )
        return ReconcileOutcome.Failed
    }
    if (editorText != lastReported) return ReconcileOutcome.EditorIsAhead

    handle.setText(appText)
    handle.setLastTextReportedByEditor(appText)
    return ReconcileOutcome.Pushed
}
