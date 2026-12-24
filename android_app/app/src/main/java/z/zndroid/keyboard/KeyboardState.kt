package z.zndroid.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

private const val DOUBLE_TAP_MILLIS = 300L

internal enum class Shift { Off, Once, CapsLock }

/** All key behaviour. The composable only reports what the fingers do. */
internal class KeyboardState(
    private val languages: List<Language>,
    private val send: (KeyboardInput) -> Unit,
) {
    var language by mutableStateOf(languages.first())
        private set
    var page by mutableStateOf(Page.Letters)
        private set
    var shift by mutableStateOf(Shift.Off)
        private set

    private var lastShiftTap = 0L
    private var typedOnSymbolPage = false
    private var held: Held? = null

    /** A key that commits on release. Identity tells two presses apart. */
    class Held(val key: KeyDef)

    /**
     * Shift, language, page keys and backspace act at once and return null.
     * Other keys commit on [up], or earlier if another key goes down first, so
     * fast overlapping taps keep their order.
     */
    fun down(key: KeyDef, timeMillis: Long): Held? {
        commitHeld()
        if (key is KeyDef.Special) {
            when (key.action) {
                Action.Shift -> {
                    tapShift(timeMillis)
                    return null
                }
                Action.Backspace -> {
                    backspace()
                    return null
                }
                Action.Language -> {
                    language = languages[(languages.indexOf(language) + 1) % languages.size]
                    return null
                }
                Action.Letters -> {
                    show(Page.Letters)
                    return null
                }
                Action.Symbols -> {
                    show(Page.Symbols)
                    return null
                }
                Action.MoreSymbols -> {
                    show(Page.MoreSymbols)
                    return null
                }
                Action.Space, Action.Enter -> Unit
            }
        }
        return Held(key).also { held = it }
    }

    fun up(press: Held) {
        if (held === press) commitHeld()
    }

    fun cancel(press: Held) {
        if (held === press) held = null
    }

    /** A long press takes over the key. False if it was already committed. */
    fun takeForPopup(press: Held): Boolean {
        if (held !== press) return false
        held = null
        return true
    }

    fun commit(text: String) {
        send(KeyboardInput.TypedText(cased(text)))
        if (shift == Shift.Once && text.first().isLetter()) shift = Shift.Off
        if (page != Page.Letters) typedOnSymbolPage = true
    }

    fun backspace() = send(KeyboardInput.KeyPress(PressedKey.Backspace))

    fun cased(text: String): String {
        if (page != Page.Letters || shift == Shift.Off) return text
        val upper = text.uppercase()
        // ß would become SS.
        return if (upper.length == text.length) upper else text
    }

    private fun commitHeld() {
        val key = held?.key ?: return
        held = null
        when (key) {
            is KeyDef.Typed -> commit(key.text)
            is KeyDef.Special -> when (key.action) {
                Action.Space -> {
                    send(KeyboardInput.TypedText(" "))
                    if (typedOnSymbolPage) show(Page.Letters)
                }
                Action.Enter -> send(KeyboardInput.KeyPress(PressedKey.Enter))
                else -> Unit
            }
            is KeyDef.Gap -> Unit
        }
    }

    private fun tapShift(timeMillis: Long) {
        shift = when {
            shift == Shift.Once && timeMillis - lastShiftTap < DOUBLE_TAP_MILLIS -> Shift.CapsLock
            shift == Shift.Off -> Shift.Once
            else -> Shift.Off
        }
        lastShiftTap = timeMillis
    }

    private fun show(newPage: Page) {
        page = newPage
        if (newPage == Page.Letters) typedOnSymbolPage = false
    }
}