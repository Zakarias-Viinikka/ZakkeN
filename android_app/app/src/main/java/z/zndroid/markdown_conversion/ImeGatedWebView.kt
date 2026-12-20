package z.zndroid.markdown_conversion

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import z.zndroid.complex_state.page_input_queue.ReceivingInput

/**
 * The shared editor-host WebView, with the soft keyboard gated by
 * [ReceivingInput].
 *
 * Gating the input connection is not enough: Chromium raises the keyboard
 * itself (its ImeAdapter calls `showSoftInput` on this view when a touch or a
 * long press focuses an editable), and that works whether or not an input
 * connection exists. The system only honours `showSoftInput` for the view it
 * considers served, i.e. the focused one. So while nobody is receiving, this
 * view is NOT FOCUSABLE (and not focusable in touch mode): it holds no Android
 * focus and cannot take it, so no touch on it (tap, hold, drag) can raise the
 * IME. It still receives touches, so the page scrolls and editor_host.html's
 * click classifier still sees the pointer events. The input connection is also
 * null while gated, as a second line.
 *
 * When [ReceivingInput] flips on, [imeGateOpened] makes the view focusable,
 * takes Android focus and shows the keyboard. When it flips off,
 * [imeGateClosed] makes it non-focusable again (which drops focus) and hides
 * the keyboard.
 *
 * The keyboard must not compose. Every focus move (a split's caret placement
 * focuses the new block) makes the IME re-attach, and the stock WebEditText
 * input type makes it open a composing region (`compositionstart`) with no key
 * pressed. cm_bridge.js deliberately leaves composing input to the browser, so
 * the letters that arrive during that window bypass the page input queue and
 * land wherever focus is when the IME commits them (test_008: letters landing
 * a block late). `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD` with
 * `TYPE_TEXT_FLAG_NO_SUGGESTIONS` makes the IME commit one character at a time
 * and never compose. The cost is CJK input (no composing region, no candidate
 * conversion), which Android accepts.
 *
 * Android-only (see INVENTED_ON_ANDROID.md).
 */
class ImeGatedWebView(context: Context) : WebView(context) {
    init {
        applyFocusGate(imeAllowed())
    }

    private fun imeAllowed(): Boolean = ReceivingInput.current() != null

    /** Focusable exactly while the keyboard may receive. Turning it off drops focus. */
    private fun applyFocusGate(allowed: Boolean) {
        if (allowed) {
            isFocusable = true
            isFocusableInTouchMode = true
        } else {
            isFocusableInTouchMode = false
            isFocusable = false
        }
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!imeAllowed()) return null
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        // No composing: visible-password commits per character on every IME,
        // NO_SUGGESTIONS asks for no candidate/composing word, and
        // NO_PERSONALIZED_LEARNING keeps the IME from remembering what is typed.
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = outAttrs.imeOptions or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return connection
    }

    override fun onCheckIsTextEditor(): Boolean {
        if (!imeAllowed()) return false
        return super.onCheckIsTextEditor()
    }

    private fun imm(): InputMethodManager? =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    /**
     * ReceivingInput went off -> on. Main thread. Takes Android focus, so every
     * caller that also wants CodeMirror's caret somewhere must set CM's DOM focus
     * BEFORE this runs (WebView gaining focus with nothing DOM-focused moves the
     * caret / focuses the title). PlaceCaret and focus_block both do.
     */
    fun imeGateOpened() {
        applyFocusGate(true)
        if (!hasFocus()) {
            // requestFocus first: requestFocusFromTouch leaves touch mode, and
            // asking a WebView for focus outside touch mode hands DOM focus to
            // the page's first node (the title). Only fall back to it if needed.
            requestFocus()
            if (!hasFocus()) requestFocusFromTouch()
        }
        imm()?.restartInput(this)
        showImeIfReceiving()
        // The focus hand-over to the IME is asynchronous; ask again shortly.
        // Idempotent, and a no-op once the gate closes.
        postDelayed({ showImeIfReceiving() }, 120L)
        postDelayed({ showImeIfReceiving() }, 400L)
    }

    /** ReceivingInput went on -> off. Main thread. */
    fun imeGateClosed() {
        applyFocusGate(false)
        val token = windowToken ?: return
        imm()?.hideSoftInputFromWindow(token, 0)
    }

    /** Idempotent. Does nothing unless receiving and the WebView holds Android focus. */
    fun showImeIfReceiving() {
        if (!imeAllowed() || !hasFocus()) return
        imm()?.showSoftInput(this, 0)
    }
}