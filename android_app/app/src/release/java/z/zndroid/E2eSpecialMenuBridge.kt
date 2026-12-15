package z.zndroid

import android.graphics.Rect
import android.view.View

object E2eSpecialMenuBridge {
    @Suppress("UNUSED_PARAMETER")
    fun attach(view: View) {}

    fun detach() {}

    @Suppress("UNUSED_PARAMETER")
    fun noteButton(label: String, bounds: Rect) {}

    @Suppress("UNUSED_PARAMETER")
    fun forget(label: String, bounds: Rect) {}

    fun boundsOf(label: String): Rect? = null

    fun clearButtons() {}
}
