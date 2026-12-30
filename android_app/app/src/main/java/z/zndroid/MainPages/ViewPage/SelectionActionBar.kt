package z.zndroid.MainPages.ViewPage

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.ui.theme.LocalFeelColors

/**
 * Copy, Cut, Paste and Select all (only Paste without a selection). Fills the
 * keyboard's top strip, or floats over the page when the keyboard is closed.
 */
@Composable
fun SelectionActionBar(
    hasSelection: Boolean,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onPaste: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
    floating: Boolean = false,
) {
    val c = LocalFeelColors.current
    val actions = if (hasSelection) {
        listOf("Copy" to onCopy, "Cut" to onCut, "Paste" to onPaste, "Select all" to onSelectAll)
    } else {
        listOf("Paste" to onPaste)
    }
    val look = if (floating) {
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.surface1)
            .border(1.dp, c.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp)
    } else {
        modifier.fillMaxSize()
    }
    Row(look, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, action) in actions) {
            Box(
                (if (floating) Modifier else Modifier.weight(1f).fillMaxHeight())
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = action)
                    .padding(horizontal = 10.dp, vertical = if (floating) 4.dp else 0.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = label,
                    style = TextStyle(
                        color = if (floating) c.fg else Color.Black,
                        fontSize = if (floating) 13.sp else 15.sp,
                    ),
                )
            }
        }
    }
}