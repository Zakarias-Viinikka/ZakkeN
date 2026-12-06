package z.zndroid.MainPages.ViewPage

import z.zndroid.markdown_conversion.Cm

/**
 * Scroll helper for the shared-host ViewPage.
 *
 * There is no Compose `ScrollState` any more: the blocks are divs inside one
 * WebView and that page scrolls itself. "Scroll to block" is therefore one call
 * into the host page, which knows the block's current position because the
 * engine pushes positions down (see `Cm.setBlockPositions`).
 */
class PageScroll {
    fun scrollToBlock(blockId: String) {
        Cm.scrollBlockIntoView(blockId)
    }
}