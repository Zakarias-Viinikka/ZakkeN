package z.zndroid.complex_state.page_input_queue

import java.util.concurrent.atomic.AtomicReference

/**
 * Which block the soft keyboard is receiving input for, or null when it is down.
 *
 * Android-only, and taken from the spike
 * `android_labs/manual_keyboard_activation`: that spike separates "which box is
 * selected" from "is input receiving", and makes ONE flag the only thing that
 * decides whether the keyboard is up. This is that flag.
 *
 * It is enforced, not just advisory: the host WebView is an `ImeGatedWebView`
 * that is not focusable while this is null (Chromium raises the keyboard itself
 * on any touch it can focus, so the input connection alone is not enough), so a touch, a hold or a
 * drag on the page cannot raise the IME by itself. Only two things turn it on:
 * a confirmed click (editor_host.html reports `tap`, cm.kt calls [turnOn]) and
 * a structural caret placement (split, merge, arrows, fresh-page focus). A
 * click outside every block turns it off.
 *
 * [onChange] fires only when the flag flips between off and on (true = on). It
 * is how the host WebView is told to re-evaluate its input connection. It can
 * be called from any thread.
 *
 * Web has no equivalent: one page, one focus owner, and the browser raises its
 * own keyboard.
 */
object ReceivingInput {
    private val block = AtomicReference<String?>(null)

    @Volatile
    var onChange: ((Boolean) -> Unit)? = null

    /** The block the keyboard is receiving for, or null. */
    fun current(): String? = block.get()

    fun turnOn(blockId: String) {
        val was = block.getAndSet(blockId)
        if (was == null) onChange?.invoke(true)
    }

    fun turnOff() {
        val was = block.getAndSet(null)
        if (was != null) onChange?.invoke(false)
    }
}