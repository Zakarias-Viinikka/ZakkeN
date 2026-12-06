package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.EditorHandle

/**
 * Apply one typed character to its target editor.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/page_input_executor/apply_typed_text_to_the_target_editor.rs.
 *
 * Target rule: the item applies to `current_target` when that is set, otherwise
 * to the editor the character physically happened in. A character is never
 * applied to a block the queue did not choose.
 *
 * Reconcile first, like web, then insert at the editor's own selection and
 * finish. There is no read-back. `Cm.insertTextAtSelection` only posts the
 * change, but every call into one WebView goes through the same post queue, so
 * the next item's snapshot, text read or insert is ordered after this one and
 * sees it. A read-back here added three bridge round trips per character and
 * proved nothing the queue's ordering does not already guarantee.
 *
 * What this does NOT wait for is the `changes` event reaching Main and updating
 * the app's copy. Nothing that types needs that. The things that do read the
 * app's copy (split, merge) wait for it themselves, in
 * `MainForApplyingQueuedPageInputInOrder.kt`.
 */
suspend fun applyTypedTextToTheTargetEditor(handle: EditorHandle, text: String) {
    reconcileBeforeInput(handle, "typed_text")

    if (TRACE_PAGE_INPUT) {
        Log.i(
            "PageInputExecutor",
            "[page input] inserting \"$text\" into editor ${handle.editorId} " +
                "(block ${handle.blockId})",
        )
    }

    handle.insertTextAtSelection(text)
}