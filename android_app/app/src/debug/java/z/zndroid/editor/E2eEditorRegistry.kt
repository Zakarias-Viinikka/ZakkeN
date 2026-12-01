package z.zndroid.editor

import android.webkit.WebView
import java.util.concurrent.ConcurrentHashMap

/**
 * Debug-only. Lets the e2e command bus reach the WebView behind a block,
 * so a test can focus it and type. Release builds get a no-op stub; see
 * src/release/java/z/zndroid/editor/E2eEditorRegistry.kt.
 *
 * Registration happens in EditableBlock's DisposableEffect, so this map
 * holds exactly the blocks with a live WebView right now.
 */
object E2eEditorRegistry {
    private val editors = ConcurrentHashMap<String, WebView>()

    fun register(blockId: String, webView: WebView) {
        editors[blockId] = webView
    }

    fun unregister(blockId: String) {
        editors.remove(blockId)
    }

    fun find(blockId: String): WebView? = editors[blockId]
}
