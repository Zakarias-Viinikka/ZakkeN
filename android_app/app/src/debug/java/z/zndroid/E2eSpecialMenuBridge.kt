package z.zndroid

import android.graphics.Rect
import android.view.View
import java.util.concurrent.ConcurrentHashMap

/**
 * Debug-only. Lets the e2e command bus press a button of the special menu the
 * way a finger does. The menu's buttons record their on-screen box while they
 * are composed; `SpecialMenu` records the window root it is attached to. The
 * `press_menu_button` command reads both and dispatches a real down/up touch
 * there, so Compose's own clickable runs the real onClick (for "Marker 1" that
 * is ViewPage.placeMarker(1)). Release builds get a no-op stub; see
 * src/release/java/z/zndroid/E2eSpecialMenuBridge.kt.
 */
object E2eSpecialMenuBridge {
    private val buttons = ConcurrentHashMap<String, Rect>()

    @Volatile
    var rootView: View? = null

    fun attach(view: View) {
        rootView = view.rootView
    }

    /** The menu left the composition: nothing it showed is on screen any more. */
    fun detach() {
        rootView = null
        buttons.clear()
    }

    fun noteButton(label: String, bounds: Rect) {
        buttons[label] = Rect(bounds)
    }

    /** Forget a button's box, unless a newer registration has replaced it. */
    fun forget(label: String, bounds: Rect) {
        buttons.remove(label, bounds)
    }

    fun boundsOf(label: String): Rect? = buttons[label]?.let { Rect(it) }

    fun clearButtons() {
        buttons.clear()
    }
}
