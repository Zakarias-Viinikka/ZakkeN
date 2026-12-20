package z.zndroid.complex_state.page_input_queue

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import z.zndroid.editor.BlockRow
import z.zndroid.markdown_conversion.Cm
import z.zndroid.markdown_conversion.CaretPlacement
import z.zndroid.markdown_conversion.FullSnapshot
import z.zndroid.markdown_conversion.Snapshot

/**
 * `EditorHandle` is how the executor talks to ONE editor.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/editor_handle.rs.
 *
 * It holds the block id, the editor id, the row (whose `textFieldValue` is the
 * app's copy of the text), the shared "last text reported by the editor" mark,
 * and the closure that runs a structural Intent through `PageSession`.
 *
 * After the page input queue lands, no code outside `page_input_executor/` and
 * this file may call `Cm.setText`, `Cm.setSelection`, `Cm.focusKeepCaret` or
 * `Cm.focus`. Every `Cm` call the executor makes goes through the methods here.
 *
 * Touchers:
 * - `EditorHandlesRegistry.kt` (register, unregister, lookup, wait). Built by
 *   `EditableBlock` once its editor is ready.
 * - `page_input_executor/` (the executor). It obtains a handle from the
 *   registry and calls the methods below.
 *
 * Android difference from web: every `Cm` call is asynchronous on Android, so
 * the reads that web does synchronously here are suspending (`currentText`,
 * `snapshot`, `selection`, `hasFocus`).
 */
class EditorHandle(
    val editorId: String,
    val blockId: String,
    val isTitle: Boolean,
    val row: BlockRow,
    private val webView: android.webkit.WebView,
    private val runIntent: (z.zndroid.markdown_conversion.Intent) -> Unit,
) {
    /**
     * The app's copy of this block's text. The executor never reads from this
     * for input decisions; it is what the app sees and what the batcher stores.
     */
    fun appText(): String = row.textFieldValue.text

    /** Write the app's copy. Only the reconcile rule and the editor's own reports call this. */
    fun setAppText(text: String) {
        val current = row.textFieldValue
        if (current.text == text) return
        row.textFieldValue = current.copy(
            text = text,
            selection = androidx.compose.ui.text.TextRange(
                current.selection.start.coerceAtMost(text.length),
                current.selection.end.coerceAtMost(text.length),
            ),
        )
    }

    /**
     * The text the editor last reported through a "changes" event or through an
     * `EditorReportedText` item. `handleChanges` writes this BEFORE writing the
     * app's copy, so a copy change that came from the editor reads as an echo
     * instead of as "someone outside changed it".
     */
    fun lastTextReportedByEditor(): String = row.lastTextReportedByEditor.get()

    fun setLastTextReportedByEditor(text: String) {
        row.lastTextReportedByEditor.set(text)
    }

    /**
     * (anchor, head, doc_len, ranges) in one bridge call. UTF-16 offsets.
     * Null when the editor never answered; the caller treats that as a failure
     * rather than deciding a key against a fabricated snapshot.
     */
    suspend fun snapshot(): Snapshot? = Cm.getSnapshot(editorId)

    /**
     * Selection, doc length, ranges, completion state AND text in one bridge call.
     * A key decision is made from this and nothing else, so the cursor and the
     * text it is applied to come from the same document.
     */
    suspend fun fullSnapshot(): FullSnapshot? = Cm.getFullSnapshot(editorId)

    /**
     * Put the caret at [place], computed inside the page from the document as it
     * is at that moment. Null when the editor never answered.
     */
    suspend fun placeCaretAtomically(place: CaretPlace): CaretPlacement? {
        val (kind, at) = when (place) {
            is CaretPlace.Start -> "start" to 0
            is CaretPlace.End -> "end" to 0
            is CaretPlace.At -> "at" to place.utf16Pos
        }
        return Cm.placeCaret(editorId, kind, at)
    }

    /** Current editor text, straight from CodeMirror. Null when it never answered. */
    suspend fun currentText(): String? = Cm.getText(editorId)

    /** Current selection, UTF-16 offsets. Null when it never answered. */
    suspend fun selection(): Pair<Int, Int>? = Cm.getSelection(editorId)

    /** Insert `text` at the selection as user typing: a "changes" event fires. */
    fun insertTextAtSelection(text: String) {
        Cm.insertTextAtSelection(editorId, text)
    }

    /** Run CodeMirror's own key handlers for this key. true = something handled it. */
    suspend fun replayKey(key: String, modifiers: KeyModifiers): Boolean =
        Cm.replayKeyToCm(editorId, key, modifiers.shift, modifiers.ctrl, modifiers.alt, modifiers.meta)

    /** Replace the document with a minimal diff, caret kept, no echo. */
    fun setText(text: String) {
        Cm.setText(editorId, text)
    }

    fun setSelection(anchor: Int, head: Int) {
        Cm.setSelection(editorId, anchor, head)
    }

    fun focusKeepCaret() {
        Cm.focusKeepCaret(editorId)
    }

    /**
     * Move Android focus to this block's WebView, so the IME types here and not
     * into the block the user was in before. `requestFocusFromTouch` is needed
     * as well as `requestFocus`: a WebView that gained focus only through
     * `requestFocus` does not bring the soft keyboard back up.
     *
     * Android-only. Web has one page and one focus owner, so web's caret
     * placement needs no equivalent.
     */
    fun requestAndroidFocus() {
        webView.post {
            // Asking a WebView that already has Android focus for it again hands
            // DOM focus to the page's first focusable element, which is the title
            // block, and the next letter lands there instead of in the block the
            // caret was just placed in (2026-12-13 device bug). The WebView is
            // shared by every block, so in the steady state it already has focus
            // and this does nothing.
            // While the keyboard gate is off the host WebView is deliberately not
            // focusable (ImeGatedWebView); a caller that wants focus turns the
            // gate on first, which is what makes the WebView take it.
            if (ReceivingInput.current() == null) return@post
            if (webView.hasFocus()) return@post
            webView.requestFocus()
            webView.requestFocusFromTouch()
            // The gate may have opened just before focus arrived (a structural
            // turnOn); ask for the keyboard now that the WebView has focus.
            (webView as? z.zndroid.markdown_conversion.ImeGatedWebView)?.showImeIfReceiving()
        }
    }

    /**
     * The reverse of [requestAndroidFocus]: the keyboard goes away. Safe to call
     * on a block that does not hold focus.
     */
    fun dropAndroidFocus() {
        webView.post {
            webView.clearFocus()
            (webView.parent as? android.view.ViewGroup)?.requestFocus()
        }
    }

    suspend fun hasFocus(): Boolean = Cm.hasFocus(editorId)

    /**
     * Waits until the app's copy of the text equals [text], without polling: it
     * reacts to the Compose state itself. True when it does, false on timeout.
     *
     * Android-only. A structural method (split, merge) reads the app's copy, and
     * the `changes` events for characters the executor just applied may still be
     * crossing from the WebView's thread to Main. Web's events are handled
     * before the next item starts, so web has no gap to wait out.
     */
    suspend fun waitForAppCopyToEqual(text: String, timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) {
            snapshotFlow { appText() }.first { it == text }
            true
        } ?: false

    /** What [waitForAppCopyToCatchUpTo] found. */
    enum class AppCopyCatchUp {
        /** The app's copy equals the text. */
        Equal,

        /** The app's copy is longer than the text: the editor moved past it. Re-read. */
        AppIsLonger,

        /** Neither within the timeout. */
        TimedOut,
    }

    /**
     * Like [waitForAppCopyToEqual], but returns as soon as the app's copy is
     * LONGER than [text]: that means more input landed after [text] was read, the
     * copy will never equal it, and waiting out the timeout would only widen the
     * window for the next letter.
     */
    suspend fun waitForAppCopyToCatchUpTo(text: String, timeoutMs: Long): AppCopyCatchUp =
        withTimeoutOrNull(timeoutMs) {
            snapshotFlow {
                val app = appText()
                when {
                    app == text -> AppCopyCatchUp.Equal
                    app.length > text.length -> AppCopyCatchUp.AppIsLonger
                    else -> null
                }
            }.first { it != null }
        } ?: AppCopyCatchUp.TimedOut

    suspend fun completionOpen(): Boolean = Cm.completionOpen(editorId)

    /** True while `Cm` still has a WebView for this editor. */
    fun editorStillExists(): Boolean = Cm.hasEditor(editorId)

    /**
     * Whether this block is still the registered one with this exact handle.
     * The block can unmount between a lookup and a call into it, so anything that
     * runs an intent re-checks this first.
     */
    fun isStillRegistered(): Boolean = getEditorHandle(blockId) === this

    /** Run a structural Intent through `PageSession`'s callbacks. */
    fun runIntent(intent: z.zndroid.markdown_conversion.Intent) {
        runIntent.invoke(intent)
    }
}
