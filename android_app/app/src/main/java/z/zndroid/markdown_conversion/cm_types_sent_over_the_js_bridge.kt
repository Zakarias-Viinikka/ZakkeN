package z.zndroid.markdown_conversion

/** The editor host page loaded into the shared WebView (see PageEditorHost). */
const val CM_EDITOR_URL: String = "file:///android_asset/markdown_web_output/editor_host.html"

/** How long one bridge read may take before it is reported as "no answer". */
const val CM_BRIDGE_READ_TIMEOUT_MS: Long = 2000

/** Events the host page forwards to the Kotlin [Cm] (CmHost.postEvent). */
sealed class CmEvent {
    data class Changes(val changes: List<Change>, val head: Int) : CmEvent()
    data class Key(
        val key: String,
        val anchor: Int,
        val head: Int,
        val docLen: Int,
        val ranges: Int,
    ) : CmEvent()
    data class LinkClick(val command: String, val rest: String) : CmEvent()
    data class Selection(val head: Int) : CmEvent()
}

/** Title info for wikilink widgets. Key in the map = page id. */
data class PageTitle(val title: String, val disabled: Boolean)

/**
 * Everything one block's editor draws about markers: its own badges, and the
 * part of the marker selection that falls inside its text. Present even when
 * both are empty, so a block that already shows a badge can be told to drop it.
 *
 * Mirror of `MarkerOverlay` in cm.rs.
 */
data class MarkerOverlay(
    /** (which marker, UTF-16 position), in this editor's own text. */
    val badges: List<Pair<String, Int>> = emptyList(),
    /** The part of the selection inside this block, UTF-16 offsets. */
    val highlight: Pair<Int, Int>? = null,
)

/** How many marker decorations are in one editor's DOM. See [Cm.markerDecorationCounts]. */
data class MarkerDecorationCounts(
    val badge1: Int,
    val badge2: Int,
    val highlight: Int,
)

/** What [Cm.getFullSnapshot] returns: one atomic read. UTF-16 offsets. */
data class FullSnapshot(
    val anchor: Int,
    val head: Int,
    val docLen: Int,
    val ranges: Int,
    val completionOpen: Boolean,
    val text: String,
)

/** What [Cm.placeCaret] returns: where the caret was put and what CM reports after. */
data class CaretPlacement(
    val pos: Int,
    val anchor: Int,
    val head: Int,
    val docLen: Int,
)

/** What [Cm.getSnapshot] returns. UTF-16 offsets. */
data class Snapshot(
    val anchor: Int,
    val head: Int,
    val docLen: Int,
    val ranges: Int,
)
