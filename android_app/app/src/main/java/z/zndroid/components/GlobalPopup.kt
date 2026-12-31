package z.zndroid.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import z.zndroid.BuildConfig
import z.zndroid.ui.theme.LocalFeelColors
import z.zndroid.ui.theme.LocalReducedMotion
import z.zndroid.ui.theme.Motion

/**
 * Global Manager for showing popups from anywhere in the app.
 *
 * API is unchanged from the previous Snackbar implementation:
 *   - show(msg)      : informational popup.
 *   - showError(msg) : error popup; rendered with the danger colour.
 *
 * Both are fire-and-forget. The backing channel is unbounded, so a popup
 * requested before [GlobalPopup] first composes (or while the activity is
 * being recreated) sits in the channel and is shown by the next collector.
 *
 * The UI is the lab's toast stack: fading in from the right with a spring,
 * a 2dp progress bar on the bottom edge, a 3dp severity tick on the top-left,
 * and a click-to-dismiss on the whole row. Toasts auto-dismiss after
 * INFO_LIFE_MS (info) or ERROR_LIFE_MS (error), coalescing on (text, isError)
 * so the same message does not stack.
 *
 * A single tap on an ERROR toast expands it in place instead of dismissing:
 * full width, the message in a scrollable block, no countdown bar, and its
 * timer is ignored while expanded. The next tap closes it. The expanded toast
 * has a "copy" button that puts the message on the clipboard.
 */
internal data class Popup(val text: String, val isError: Boolean)

object GlobalPopupManager {
    private val channel = Channel<Popup>(capacity = Channel.UNLIMITED)

    fun show(message: String) {
        if (BuildConfig.DEBUG) {
            Log.i("GlobalPopup", message)
        }
        channel.trySend(Popup(message, isError = false))
    }

    fun showError(message: String) {
        if (BuildConfig.DEBUG) {
            Log.e("GlobalPopup", message)
        }
        val cleaned = message
            .removePrefix("ERROR: ")
            .removePrefix("Error: ")
            .removePrefix("error: ")
        channel.trySend(Popup(cleaned, isError = true))
    }

    internal val events = channel.receiveAsFlow()
}

internal data class LivePopup(
    val id: Long,
    val text: String,
    val isError: Boolean,
    val bornMs: Long,
    val lifeMs: Long,
    val expanded: Boolean = false,
)

private const val INFO_LIFE_MS = 3200L
private const val ERROR_LIFE_MS = 5000L
private const val MAX_VISIBLE = 4

@Composable
fun GlobalPopup() {
    val reduced = LocalReducedMotion.current
    val live = remember { mutableStateListOf<LivePopup>() }
    var nextId by remember { mutableLongStateOf(1L) }
    var clock by remember { mutableLongStateOf(0L) }
    var lastFrameNanos by remember { mutableLongStateOf(0L) }

    // One frame loop owns the virtual clock. It only runs while at least one
    // toast still has a running countdown, so an idle app — or one showing
    // only expanded toasts — requests no frames at all.
    val isTicking = live.any { !it.expanded }
    LaunchedEffect(isTicking) {
        if (!isTicking) return@LaunchedEffect
        lastFrameNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastFrameNanos == 0L) {
                    lastFrameNanos = now
                    return@withFrameNanos
                }
                val dt = ((now - lastFrameNanos) / 1_000_000L).coerceAtMost(64L)
                lastFrameNanos = now
                clock += dt
                // An expanded toast ignores its own countdown; it leaves only
                // when the user taps it again.
                live.removeAll { clock - it.bornMs >= it.lifeMs && !it.expanded }
            }
        }
    }

    LaunchedEffect(Unit) {
        GlobalPopupManager.events.collect { msg ->
            val existing = live.firstOrNull { it.text == msg.text && it.isError == msg.isError }
            if (existing != null) {
                val idx = live.indexOf(existing)
                live[idx] = existing.copy(bornMs = clock)
            } else {
                if (live.size >= MAX_VISIBLE) {
                    val oldest = live.indexOfFirst { !it.expanded }
                    live.removeAt(if (oldest >= 0) oldest else 0)
                }
                val life = if (msg.isError) ERROR_LIFE_MS else INFO_LIFE_MS
                live.add(LivePopup(nextId++, msg.text, msg.isError, clock, life))
            }
        }
    }

    if (live.isEmpty()) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .navigationBarsPadding()
            .padding(16.dp),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            live.forEach { p ->
                key(p.id) {
                    PopupToast(
                        popup = p,
                        clock = clock,
                        reduced = reduced,
                        onExpand = {
                            val idx = live.indexOfFirst { it.id == p.id }
                            if (idx >= 0) live[idx] = live[idx].copy(expanded = true)
                        },
                        onDismiss = { live.remove(p) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PopupToast(
    popup: LivePopup,
    clock: Long,
    reduced: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalFeelColors.current
    val context = LocalContext.current
    val alpha = remember { Animatable(if (reduced) 1f else 0f) }
    val dx = remember { Animatable(if (reduced) 0f else 28f) }
    LaunchedEffect(popup.id) {
        if (!reduced) {
            coroutineScope {
                launch { alpha.animateTo(1f, tween(180)) }
                launch { dx.animateTo(0f, tween(380, easing = Motion.easeSpring)) }
            }
        }
    }
    val expanded = popup.expanded
    val pct = ((clock - popup.bornMs).toFloat() / popup.lifeMs.toFloat()).coerceIn(0f, 1f)
    val barColor = if (popup.isError) colors.danger else colors.accent
    // Info taps still dismiss. An error tap opens it; once open, a tap closes it.
    val onTap = {
        if (popup.isError && !expanded) onExpand() else onDismiss()
    }

    Row(
        Modifier
            .then(if (expanded) Modifier.fillMaxWidth() else Modifier.widthIn(max = 340.dp))
            .graphicsLayer {
                this.alpha = alpha.value.coerceIn(0f, 1f)
                translationX = dx.value * density
            }
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surface1)
            .border(1.dp, colors.border, RoundedCornerShape(6.dp))
            .drawBehind {
                // No countdown bar while expanded: the timer is not running.
                if (!expanded) {
                    val h = size.height
                    drawLine(
                        color = barColor,
                        start = Offset(0f, h),
                        end = Offset(size.width * (1f - pct), h),
                        strokeWidth = 2f * density,
                    )
                }
                drawLine(
                    color = barColor,
                    start = Offset(0f, 0f),
                    end = Offset(3f * density, 0f),
                    strokeWidth = 3f * density,
                )
            }
            .clickable { onTap() }
            .clearAndSetSemantics {
                // e2e reads this: "popup|<error|info>|<message>"
                contentDescription = "popup|${if (popup.isError) "error" else "info"}|${popup.text}"
                onClick { onTap(); true }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(8.dp)
                .background(barColor, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                if (popup.isError) "Error" else "Info",
                style = TextStyle(
                    color = colors.fg,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            if (expanded) {
                Column(
                    Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    BasicText(
                        popup.text,
                        style = TextStyle(color = colors.fg, fontSize = 13.sp),
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        "Tap to close",
                        style = TextStyle(color = colors.fgFaint, fontSize = 11.sp),
                    )
                    BasicText(
                        "copy",
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("error", popup.text))
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        style = TextStyle(color = colors.fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    )
                }
            } else {
                BasicText(
                    popup.text,
                    style = TextStyle(color = colors.fgDim, fontSize = 12.sp),
                )
            }
        }
    }
}