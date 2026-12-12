package z.zndroid.MainPages.ViewPage

import z.zndroid.markdown_conversion.Cm

/**
 * Scroll helper for the shared-host ViewPage.
 *
 * There is no Compose `ScrollState` any more: the blocks are divs inside one
 * WebView, laid out in normal document flow, and that page scrolls itself.
 * "Scroll to block" is therefore one call into the host page, which reads the
 * block's box out of the DOM with `getBoundingClientRect` and scrolls to it.
 */
class PageScroll {
    fun scrollToBlock(blockId: String) {
        Cm.scrollBlockIntoView(blockId)
    }
}