package z.zndroid.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import kotlin.math.roundToInt

private const val REPEAT_START_MILLIS = 400L
private const val REPEAT_INTERVAL_MILLIS = 50L
private const val LONG_PRESS_MILLIS = 300L
private val POPUP_CELL_WIDTH = 40.dp
private val POPUP_HEIGHT = 52.dp
private val ROW_HEIGHT = 52.dp
private val VERTICAL_PADDING = 6.dp

private val STRIP_HEIGHT = 30.dp

/** Height of the letter page: the top strip, four rows and the panel's vertical padding. */
val KEYBOARD_HEIGHT = STRIP_HEIGHT + ROW_HEIGHT * 4 + VERTICAL_PADDING * 2

private data class OpenPopup(val choices: List<String>, val primary: Int, val selected: Int)

/** The first language is the one the keyboard opens with. */
@Composable
fun Keyboard(
    onInput: (KeyboardInput) -> Unit,
    modifier: Modifier = Modifier,
    languages: List<Language> = listOf(Language.English, Language.Swedish),
    strip: @Composable () -> Unit = {},
    onMenu: () -> Unit = {},
) {
    val currentOnInput by rememberUpdatedState(onInput)
    val currentOnMenu by rememberUpdatedState(onMenu)
    val state = remember(languages) {
        KeyboardState(languages, { currentOnMenu() }) { currentOnInput(it) }
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(Color(0xD9E8EAED))
            .padding(horizontal = 3.dp, vertical = 6.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(STRIP_HEIGHT)) { strip() }
        for (row in rowsFor(state.page, state.language)) {
            Row(Modifier.fillMaxWidth().height(52.dp)) {
                val middle = row.sumOf { it.width.toDouble() }.toFloat() / 2
                var before = 0f
                for (key in row) {
                    // Popups open towards the middle of the keyboard.
                    val rightHalf = before + key.width / 2 > middle
                    before += key.width
                    if (key is KeyDef.Gap) {
                        Spacer(Modifier.weight(key.width))
                    } else {
                        KeyButton(key, state, rightHalf, Modifier.weight(key.width).fillMaxHeight())
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyButton(key: KeyDef, state: KeyboardState, rightHalf: Boolean, modifier: Modifier) {
    var pressed by remember(key) { mutableStateOf(false) }
    var popup by remember(key) { mutableStateOf<OpenPopup?>(null) }
    val color = when {
        pressed -> Color(0xFFBDC1C6)
        key is KeyDef.Special && key.action != Action.Space -> Color(0xFFD2D5DA)
        else -> Color.White
    }
    // The touch area is the whole cell; the padding after it only draws the gap.
    Box(
        modifier = modifier
            .pointerInput(key, state, rightHalf) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    try {
                        val held = state.down(key, down.uptimeMillis)
                        if (key is KeyDef.Special && key.action == Action.Backspace) {
                            var wait = REPEAT_START_MILLIS
                            while (withTimeoutOrNull(wait) { waitForRelease(down.id); true } == null) {
                                state.backspace()
                                wait = REPEAT_INTERVAL_MILLIS
                            }
                        } else if (held == null) {
                            waitForRelease(down.id)
                        } else {
                            val choices = (key as? KeyDef.Typed)?.popup.orEmpty()
                            var up: PointerInputChange? = null
                            val longPressed = if (choices.isEmpty()) {
                                up = waitForRelease(down.id)
                                false
                            } else {
                                withTimeoutOrNull(LONG_PRESS_MILLIS) {
                                    up = waitForRelease(down.id)
                                    true
                                } == null
                            }
                            if (!longPressed) {
                                if (up != null) state.up(held) else state.cancel(held)
                            } else if (state.takeForPopup(held)) {
                                val shown = if (rightHalf) choices.reversed() else choices
                                val primary = if (rightHalf) shown.lastIndex else 0
                                popup = OpenPopup(shown, primary, primary)
                                // Follow the finger, also outside the key.
                                while (true) {
                                    val change = awaitPointerEvent().changes
                                        .firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        if (!change.isConsumed) {
                                            popup?.let { state.commit(it.choices[it.selected]) }
                                        }
                                        break
                                    }
                                    val moved = change.position.x - down.position.x
                                    val steps = (moved / POPUP_CELL_WIDTH.toPx()).roundToInt()
                                    popup = popup?.copy(
                                        selected = (primary + steps).coerceIn(shown.indices)
                                    )
                                }
                            }
                        }
                    } finally {
                        pressed = false
                        popup = null
                    }
                }
            }
            .padding(horizontal = 3.dp, vertical = 4.dp)
            .background(color, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            key is KeyDef.Special && key.action == Action.Shift -> ShiftIcon(state.shift)
            key is KeyDef.Special && key.action == Action.Enter -> EnterIcon()
            else -> BasicText(
                text = label(key, state),
                style = TextStyle(
                    color = Color.Black,
                    fontSize = if (key is KeyDef.Typed) 22.sp else 16.sp,
                ),
            )
        }
        val hint = (key as? KeyDef.Typed)?.popup?.firstOrNull()
        if (hint != null && hint.first().isDigit()) {
            BasicText(
                text = hint,
                style = TextStyle(color = Color.Gray, fontSize = 10.sp),
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 3.dp),
            )
        }
        popup?.let { CharacterPopup(it, state) }
    }
}

@Composable
private fun CharacterPopup(popup: OpenPopup, state: KeyboardState) {
    val offset = with(LocalDensity.current) {
        IntOffset(
            x = -(POPUP_CELL_WIDTH.toPx() * popup.primary).roundToInt(),
            y = -POPUP_HEIGHT.toPx().roundToInt(),
        )
    }
    Popup(offset = offset) {
        Row(
            Modifier
                .shadow(6.dp, RoundedCornerShape(8.dp))
                .background(Color.White, RoundedCornerShape(8.dp))
        ) {
            popup.choices.forEachIndexed { index, choice ->
                val selected = index == popup.selected
                Box(
                    modifier = Modifier
                        .size(POPUP_CELL_WIDTH, POPUP_HEIGHT)
                        .background(
                            if (selected) Color(0xFF1A73E8) else Color.Transparent,
                            RoundedCornerShape(8.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = state.cased(choice),
                        style = TextStyle(
                            color = if (selected) Color.White else Color.Black,
                            fontSize = 22.sp,
                        ),
                    )
                }
            }
        }
    }
}

private fun label(key: KeyDef, state: KeyboardState): String = when (key) {
    is KeyDef.Typed -> state.cased(key.text)
    is KeyDef.Gap -> ""
    is KeyDef.Special -> when (key.action) {
        Action.Shift, Action.Enter -> "" // drawn as icons
        Action.Backspace -> "⌫"
        Action.Space -> ""
        Action.Menu -> "⋯"
        Action.Letters -> "ABC"
        Action.Symbols -> "?123"
        Action.MoreSymbols -> "=\\<"
    }
}

/** Unlike waitForUpOrCancellation, a finger that drifts off the key still counts. */
private suspend fun AwaitPointerEventScope.waitForRelease(id: PointerId): PointerInputChange? {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return null
        // A cancelled gesture arrives as an already consumed release.
        if (!change.pressed) return change.takeUnless { it.isConsumed }
    }
}
