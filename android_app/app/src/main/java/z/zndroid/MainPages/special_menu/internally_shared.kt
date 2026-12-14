package z.zndroid.MainPages.special_menu

/** A page whose title matched a query. Mirror of web's TitleMatch. */
data class TitleMatch(val title: String, val pageId: String)

/** Options the keyword picker can surface. MakeNewPageAndLinkToIt is a placeholder (web's NewPage is a stub too). */
sealed class MenuOption {
    object MakeNewPageAndLinkToIt : MenuOption()
    object LinkToExistingPage : MenuOption()
    object MarkerMenu : MenuOption()
    object DeleteGroup : MenuOption()
}

/**
 * Everything the marker widget needs from the page that owns the marker state:
 * which of the two markers exist, whether the span between them is a real
 * selection, and the six actions the widget and the marker menu can trigger.
 *
 * Mirror of web's `MarkerMenuHandles`. The callbacks are `() -> Unit` because
 * the owner reads the markers and the caret itself, exactly like web's
 * container reads `last_edit` and its marker signals.
 */
class MarkerMenuHandles(
    val hasMarker1: () -> Boolean,
    val hasMarker2: () -> Boolean,
    /** Both markers exist and the span between them is not empty. Gates the three selection actions. */
    val hasSelection: () -> Boolean,
    val placeMarker1: () -> Unit,
    val placeMarker2: () -> Unit,
    val clearMarkers: () -> Unit,
    val copySelection: () -> Unit,
    val cutSelection: () -> Unit,
    val deleteSelection: () -> Unit,
    val groupSelection: () -> Unit,
)
