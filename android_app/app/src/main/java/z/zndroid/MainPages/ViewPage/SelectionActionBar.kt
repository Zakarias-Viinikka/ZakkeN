package z.zndroid.MainPages.ViewPage

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.ui.theme.LocalFeelColors

/** The word-selection popup: Copy, Cut and Select all, shown after a long press. */
@Composable
fun SelectionActionBar(
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalFeelColors.current
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.surface1)
            .border(1.dp, c.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((label, action) in listOf(
            "Copy" to onCopy,
            "Cut" to onCut,
            "Select all" to onSelectAll,
        )) {
            BasicText(
                text = label,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = action)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                style = TextStyle(color = c.fg, fontSize = 13.sp),
            )
        }
    }
}
