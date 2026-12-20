package z.zndroid.markdown_conversion

import android.content.Context
import android.util.Log
import android.webkit.WebView
import z.zndroid.complex_state.page_input_queue.ReceivingInput

/**
 * Owns the ONE WebView that holds every block's editor.
 *
 * Android used to give every block its own WebView, and each one booted its own
 * CodeMirror: measured on the emulator, 67 ms to have the blocks in memory and
 * another 1200 ms cold / 260 ms warm for the editors to come up. Web has one
 * document with all editors as ordinary DOM children and mounts them in the same
 * frame the block appears. This class is the Android side of that shape: one
 * page, loaded once, kept loaded, with every block a div inside it.
 *
 * The page itself is `assets/markdown_web_output/editor_host.html`, and the
 * bridge into it is [Cm.attachHost] / `Cm.create`. Nothing else talks to the
 * WebView directly.
 *
 * Android-only difference vs web (see INVENTED_ON_ANDROID.md): web's host is the
 * page the app is rendered into, so it cannot outlive the route. Android's is a
 * WebView that is detached from the Compose hierarchy between pages, which is
 * exactly what lets the renderer start-up be paid once at app launch instead of
 * once per page open.
 */
object PageEditorHost {
    private const val TAG = "PageEditorHost"

    @Volatile
    private var host: WebView? = null

    /**
     * Build and load the host during app start-up, so the first page open does
     * not pay the renderer start-up. Called from MainActivity.
     */
    fun prewarm(context: Context) {
        acquire(context)
    }

    /**
     * The host page to render a page's blocks into. The first call creates it and
     * starts loading `editor_host.html`; every later call returns the same, already
     * loaded, WebView.
     *
     * On Main. Returns a WebView that is not attached to any parent, so the caller
     * (an `AndroidView`) can take it.
     */
    fun acquire(context: Context): WebView {
        val existing = host
        if (existing != null && !Cm.hostIsDead()) return existing
        if (existing != null) {
            // The renderer crashed. Everything in the page went with it, and the
            // blocks of the page that was open are gone too; the next open
            // rebuilds them. Keep the app alive and start a fresh host.
            Log.e(
                TAG,
                "err_msg=the editor host's render process is gone, so a new one was built, " +
                    "method=acquire, file=markdown_conversion/PageEditorHost.kt",
            )
            (existing.parent as? android.view.ViewGroup)?.removeView(existing)
            runCatching { existing.destroy() }
            host = null
        }
        val app = context.applicationContext ?: context
        val webView = ImeGatedWebView(app)
        // The keyboard follows ReceivingInput: when it flips, the WebView becomes
        // focusable, takes focus and raises the IME (or drops focus and hides it).
        ReceivingInput.onChange = { on ->
            webView.post { if (on) webView.imeGateOpened() else webView.imeGateClosed() }
        }
        Cm.attachHost(webView)
        host = webView
        return webView
    }

    /**
     * The page that used [webView] is gone. The host stays loaded on purpose: the
     * next page open reuses it, which is the whole point of prewarming.
     */
    fun release(webView: WebView) {
        // The AndroidView detaches it from the window by itself. Everything inside
        // it (the JS context, the loaded page) lives on.
    }
}
