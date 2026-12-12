package z.zndroid.complex_state.page_input_queue

/**
 * Which block the soft keyboard is receiving input for, or null when it is down.
 *
 * Android-only, and taken from the spike
 * `android_labs/manual_keyboard_activation`: that spike separates "which box is
 * selected" from "is input receiving", and makes ONE flag the only thing that
 * decides whether the keyboard is up. This is that flag. A touch on a WebView
 * raises the IME on its own, but nothing may *decide* the keyboard's state except
 * a write here.
 *
 * Web has no equivalent: one page, one focus owner, and the browser raises its
 * own keyboard.
 */
object ReceivingInput {
    @Volatile
    private var block: String? = null

    /** The block the keyboard is receiving for, or null. */
    fun current(): String? = block

    fun turnOn(blockId: String) {
        block = blockId
    }

    fun turnOff() {
        block = null
    }
}
