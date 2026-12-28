package z.zndroid.MainPages.special_menu

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import z.zndroid.E2eSpecialMenuBridge
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.ui.theme.LocalFeelColors

// Double-tap detector, ported from android_labs/special_menu/MainActivity.kt::interceptDoubleTap.
// Listens at PointerEventPass.Initial so it sees the down event before the WebView.
// Neither tap is consumed. Consuming a down this early stops Compose from handing it
// to the AndroidView child, so the WebView never sees the second tap at all — and
// editor_host.html's double-tap guard needs to see it: that is how it knows the two
// taps are a double tap and puts the caret back where it was before them
// (test_019_double_tap_marker.py).
fun Modifier.interceptDoubleTap(
    isIgnored: () -> Boolean,
    onDoubleTap: () -> Unit,
): Modifier = pointerInput(Unit) {
    var lastTapTime = 0L
    val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val down = event.changes.firstOrNull { it.changedToDown() }
            if (down != null) {
                val currentTime = System.currentTimeMillis()
                if (isIgnored()) {
                    // Neither fires nor counts as the first tap of a pair.
                    lastTapTime = 0L
                } else if (currentTime - lastTapTime < doubleTapTimeout) {
                    onDoubleTap()
                    lastTapTime = 0L
                } else {
                    lastTapTime = currentTime
                }
            }
        }
    }
}

/** Reports whether any finger is down on this element. Consumes nothing. */
fun Modifier.trackWhetherTouched(onChange: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                onChange(event.changes.any { it.pressed })
            }
        } finally {
            // The element can leave the screen with a finger still on it.
            onChange(false)
        }
    }
}

private const val KEYWORD_NEW_PAGE = "new page"
private const val KEYWORD_LINK_TO_EXISTING = "link to existing page"
private const val KEYWORD_MARKER = "marker"
private const val KEYWORD_DRAG_HANDLES = "drag handles"
private const val KEYWORD_DELETE_GROUP = "delete group"

/**
 * Special menu overlay. Mirrors web's leptos_components/special_menu/core.rs.
 *
 * First screen: keyword search field. "Link to existing page" is wired, and
 * "marker" renders as the marker widget (MarkerCmp.kt) instead of a plain row,
 * the way web's KEYWORD_PICKER renders that one entry as its own component.
 * Second screen: the title picker (LinkToExistingPage.kt) or the marker menu.
 *
 * Picking a title invokes [onFinishLinkingToExistingPage]; the caller inserts
 * the wikilink. The marker widget's actions reach the page through
 * [markerHandles], which the owner (ViewPage) builds from its own state.
 */
@Composable
fun SpecialMenu(
    onDismiss: () -> Unit,
    onFinishLinkingToExistingPage: (TitleMatch) -> Unit,
    onFinishLinkingToNewPage: (String) -> Unit,
    markerHandles: MarkerMenuHandles,
    onToggleDragHandles: () -> Unit,
    onDeleteGroupAtCaret: () -> Unit,
    initialOption: MenuOption? = null,
) {
    val colors = LocalFeelColors.current
    var menuState by remember { mutableStateOf<MenuOption?>(initialOption) }
    BackHandler(enabled = true) { onDismiss() }
    // The window this menu is on, so the e2e bus can press its buttons with
    // real touches. Release builds get a no-op bridge.
    val menuView = LocalView.current
    DisposableEffect(menuView) {
        E2eSpecialMenuBridge.attach(menuView)
        onDispose { E2eSpecialMenuBridge.detach() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            // The menu rides above the keyboard instead of hiding under it.
            .imePadding()
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 340.dp)
                .fillMaxWidth(0.9f)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface1)
                .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (menuState != null) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(colors.surface2)
                                .clickable { menuState = null },
                            contentAlignment = Alignment.Center
                        ) {
                            BasicText("‹", style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = colors.fg))
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    BasicText(
                        text = when (menuState) {
                            null -> "Special menu"
                            is MenuOption.LinkToExistingPage -> "Link to existing page"
                            is MenuOption.MakeNewPageAndLinkToIt -> "New page"
                            is MenuOption.MarkerMenu -> "Marker menu"
                            is MenuOption.DeleteGroup -> "Delete group"
                        },
                        style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.fg),
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.surface2)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        BasicText("✕", style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.fg))
                    }
                }
                when (menuState) {
                    null -> WriteField(
                        onSelect = { menuState = it },
                        markerHandles = markerHandles,
                        onOpenMarkerMenu = { menuState = MenuOption.MarkerMenu },
                        onToggleDragHandles = {
                            onToggleDragHandles()
                            onDismiss()
                        },
                    )
                    is MenuOption.LinkToExistingPage -> LinkToExistingPage(
                        onFinish = { onFinishLinkingToExistingPage(it); menuState = null }
                    )
                    is MenuOption.MakeNewPageAndLinkToIt -> LinkToNewPage(
                        onFinish = { onFinishLinkingToNewPage(it); menuState = null }
                    )
                    is MenuOption.MarkerMenu -> MarkerMenu(markerHandles)
                    is MenuOption.DeleteGroup -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface2)
                            .clickable { onDeleteGroupAtCaret() }
                            .padding(12.dp)
                    ) {
                        BasicText(
                            "delete group",
                            style = TextStyle(fontSize = 15.sp, color = colors.fg)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WriteField(
    onSelect: (MenuOption) -> Unit,
    markerHandles: MarkerMenuHandles,
    onOpenMarkerMenu: () -> Unit,
    onToggleDragHandles: () -> Unit,
) {
    val colors = LocalFeelColors.current
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        // Give the page's WebView a moment to let go of Android focus, then
        // take it with the search field and raise the keyboard.
        delay(120)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    // Matching mirrors web: key.contains(query.lowercase()). The marker entry is
    // not a plain row: it carries the marker buttons inline, so it renders as
    // MarkerWidget the way web's KEYWORD_PICKER renders that one entry as its
    // own component.
    val matches = remember(text) {
        val query = text.lowercase()
        buildList {
            if (KEYWORD_NEW_PAGE.contains(query)) add(KEYWORD_NEW_PAGE)
            if (KEYWORD_LINK_TO_EXISTING.contains(query)) add(KEYWORD_LINK_TO_EXISTING)
            if (KEYWORD_MARKER.contains(query)) add(KEYWORD_MARKER)
            if (KEYWORD_DRAG_HANDLES.contains(query)) add(KEYWORD_DRAG_HANDLES)
            if (KEYWORD_DELETE_GROUP.contains(query)) add(KEYWORD_DELETE_GROUP)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                .padding(10.dp),
            textStyle = TextStyle(fontSize = 15.sp, color = colors.fg),
            singleLine = true,
            decorationBox = { inner ->
                if (text.isEmpty()) {
                    BasicText("Search keywords...", style = TextStyle(fontSize = 15.sp, color = colors.fgFaint))
                }
                inner()
            }
        )
        matches.forEach { keyword ->
            if (keyword == KEYWORD_MARKER) {
                MarkerWidget(
                    handles = markerHandles,
                    onOpenMarkerMenu = onOpenMarkerMenu,
                )
                return@forEach
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface2)
                    .clickable {
                        when (keyword) {
                            KEYWORD_NEW_PAGE -> onSelect(MenuOption.MakeNewPageAndLinkToIt)
                            KEYWORD_DRAG_HANDLES -> onToggleDragHandles()
                            KEYWORD_DELETE_GROUP -> onSelect(MenuOption.DeleteGroup)
                            else -> onSelect(MenuOption.LinkToExistingPage)
                        }
                    }
                    .padding(12.dp)
            ) {
                BasicText(keyword, style = TextStyle(fontSize = 15.sp, color = colors.fg))
            }
        }
    }
}
