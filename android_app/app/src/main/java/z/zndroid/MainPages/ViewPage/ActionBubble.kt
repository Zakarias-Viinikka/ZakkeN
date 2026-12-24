package z.zndroid.MainPages.ViewPage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.ui.theme.LocalFeelColors

/**
 * Everything a bubble slot can run. These are the special menu's buttons:
 * the marker widget, the marker menu's four actions, and the three keyword rows.
 * ViewPage maps each one onto the same handles the special menu uses.
 */
enum class BubbleAction(val label: String) {
    Marker1("Marker 1"),
    Marker2("Marker 2"),
    ClearMarkers("Clear markers"),
    Copy("Copy"),
    Cut("Cut"),
    Delete("Delete"),
    Group("Group"),
    LinkPage("Link to page"),
    DragHandles("Drag handles"),
    DeleteGroup("Delete group"),
}

/**
 * Which action sits in which slot of which bubble page. In memory only for now:
 * it survives page navigation but not an app restart.
 */
object ActionBubbleLayout {
    const val PAGE_COUNT = 3
    const val SLOTS_PER_PAGE = 8
    private const val SLOT_ROWS = 4
    private const val SLOT_COLUMNS = 2

    val rows: Int get() = SLOT_ROWS
    val columns: Int get() = SLOT_COLUMNS

    private val slots = mutableStateListOf<BubbleAction?>().apply {
        repeat(PAGE_COUNT * SLOTS_PER_PAGE) { add(null) }
        this[0] = BubbleAction.Marker1
        this[1] = BubbleAction.Marker2
        this[2] = BubbleAction.ClearMarkers
        this[3] = BubbleAction.Copy
    }

    fun get(page: Int, slot: Int): BubbleAction? = slots[page * SLOTS_PER_PAGE + slot]

    fun set(page: Int, slot: Int, action: BubbleAction?) {
        slots[page * SLOTS_PER_PAGE + slot] = action
    }
}

/** The floating button at the bottom right of the page. */
@Composable
fun ActionBubble(onClick: () -> Unit) {
    val colors = LocalFeelColors.current
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(colors.surface2.copy(alpha = 0.72f))
            .border(1.dp, colors.accent.copy(alpha = 0.8f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            "⋯",
            style = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = colors.accent),
        )
    }
}

/**
 * The full-screen menu behind the bubble. Eight slots per page (4 rows of 2),
 * a left arrow in the bottom left corner and a right arrow in the bottom right
 * corner to flip pages, and a long press on a slot to choose which action lives
 * there. Tapping a slot runs its action; closing is up to [onRun]'s caller
 * (ViewPage closes the overlay for every action).
 */
@Composable
fun ActionBubbleOverlay(
    onDismiss: () -> Unit,
    onRun: (BubbleAction) -> Unit,
    isEnabled: (BubbleAction) -> Boolean,
) {
    val colors = LocalFeelColors.current
    var page by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Int?>(null) }

    BackHandler(enabled = true) {
        if (picking != null) picking = null else onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface1)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.surface2)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        "✕",
                        style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.fg),
                    )
                }
                Spacer(Modifier.weight(1f))
                BasicText(
                    "Page ${page + 1} / ${ActionBubbleLayout.PAGE_COUNT}",
                    style = TextStyle(fontSize = 14.sp, color = colors.fgDim),
                )
            }
            for (rowIndex in 0 until ActionBubbleLayout.rows) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (col in 0 until ActionBubbleLayout.columns) {
                        val slot = rowIndex * ActionBubbleLayout.columns + col
                        val action = ActionBubbleLayout.get(page, slot)
                        SlotCell(
                            action = action,
                            enabled = action != null && isEnabled(action),
                            onClick = {
                                if (action == null) picking = slot
                                else if (isEnabled(action)) onRun(action)
                            },
                            onLongClick = { picking = slot },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArrowButton("‹") {
                    page = (page - 1 + ActionBubbleLayout.PAGE_COUNT) % ActionBubbleLayout.PAGE_COUNT
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.surface2)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        "✕",
                        style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.fg),
                    )
                }
                Spacer(Modifier.weight(1f))
                ArrowButton("›") {
                    page = (page + 1) % ActionBubbleLayout.PAGE_COUNT
                }
            }
        }

        val pickSlot = picking
        if (pickSlot != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { picking = null },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 340.dp)
                        .fillMaxWidth(0.9f)
                        .heightIn(max = 520.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.surface1)
                        .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(
                        "Set slot ${pickSlot + 1} on page ${page + 1}",
                        style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.fg),
                    )
                    PickerRow("(empty)") {
                        ActionBubbleLayout.set(page, pickSlot, null)
                        picking = null
                    }
                    BubbleAction.entries.forEach { candidate ->
                        PickerRow(candidate.label) {
                            ActionBubbleLayout.set(page, pickSlot, candidate)
                            picking = null
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArrowButton(label: String, onClick: () -> Unit) {
    val colors = LocalFeelColors.current
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .width(88.dp)
            .fillMaxHeight()
            .clip(shape)
            .background(colors.surface2)
            .border(1.dp, colors.border, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold, color = colors.fg),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.SlotCell(
    action: BubbleAction?,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LocalFeelColors.current
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(shape)
            .background(if (enabled) colors.surface2 else colors.surface1)
            .border(1.dp, colors.border, shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = action?.label ?: "Hold to set",
            style = TextStyle(
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    action == null -> colors.fgFaint
                    enabled -> colors.fg
                    else -> colors.fgFaint
                },
            ),
        )
    }
}

@Composable
private fun PickerRow(label: String, onClick: () -> Unit) {
    val colors = LocalFeelColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface2)
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        BasicText(label, style = TextStyle(fontSize = 15.sp, color = colors.fg))
    }
}