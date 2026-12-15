package z.zndroid.MainPages.special_menu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.E2eSpecialMenuBridge
import z.zndroid.ui.theme.LocalFeelColors

/**
 * The "marker" entry in the special menu's keyword list, and the marker menu
 * page behind it. Mirror of web's `special_menu/cmp/marker_cmp.rs`.
 *
 * Row one is always there, so a marker can be placed without going into the
 * marker menu. Row two appears once at least one marker exists: Clear, plus the
 * way into the marker menu once both exist.
 */
@Composable
fun MarkerWidget(
    handles: MarkerMenuHandles,
    onOpenMarkerMenu: () -> Unit,
) {
    val colors = LocalFeelColors.current
    val anyMarker = handles.hasMarker1() || handles.hasMarker2()
    val bothMarkers = handles.hasMarker1() && handles.hasMarker2()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MenuButton("Marker 1", enabled = true) { handles.placeMarker1() }
            MenuButton("Marker 2", enabled = true) { handles.placeMarker2() }
        }
        if (anyMarker) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MenuButton("Clear", enabled = true) { handles.clearMarkers() }
                if (bothMarkers) {
                    MenuButton("Marker Menu", enabled = true) {
                        onOpenMarkerMenu()
                    }
                }
            }
        }
    }
}

/**
 * The marker menu page itself, reached from the widget above. The three actions
 * only do anything while both markers exist and the span between them is not
 * empty, so they are disabled rather than hidden: a menu whose rows move around
 * is worse than one with dead buttons.
 */
@Composable
fun MarkerMenu(handles: MarkerMenuHandles) {
    val enabled = handles.hasSelection()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MenuButton("Copy", enabled = enabled) { handles.copySelection() }
            MenuButton("Cut", enabled = enabled) { handles.cutSelection() }
            MenuButton("Delete", enabled = enabled) { handles.deleteSelection() }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MenuButton("Group", enabled = enabled) { handles.groupSelection() }
        }
    }
}

/**
 * One button of the special menu. `core.kt` draws its rows inline; this is the
 * same look, kept here so the marker rows and the marker menu agree.
 */
@Composable
private fun MenuButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalFeelColors.current
    // Where this button is on screen, so the e2e bus can press it where a
    // finger would. Release builds get a no-op bridge.
    val bounds = remember { mutableStateOf<android.graphics.Rect?>(null) }
    DisposableEffect(label) {
        onDispose {
            bounds.value?.let { E2eSpecialMenuBridge.forget(label, it) }
        }
    }
    Box(
        modifier = Modifier
            .onGloballyPositioned { coords ->
                val b = coords.boundsInWindow()
                val r = android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
                bounds.value = r
                E2eSpecialMenuBridge.noteButton(label, r)
            }
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) colors.surface2 else colors.surface1)
            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        BasicText(
            label,
            style = TextStyle(
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) colors.fg else colors.fgFaint
            )
        )
    }
}
