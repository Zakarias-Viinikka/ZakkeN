package z.zndroid.MainPages.special_menu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import z.zndroid.ui.theme.LocalFeelColors

/**
 * New page title input for MenuOption.MakeNewPageAndLinkToIt. Mirrors web's
 * leptos_components/special_menu/cmp/link_to_new.rs: one text field and one
 * button that hands the typed title to the caller. The caller creates the
 * page and inserts the link, the same way web's cb_link_to_new_page does.
 */
@Composable
fun LinkToNewPage(onFinish: (String) -> Unit) {
    val colors = LocalFeelColors.current
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { focus.requestFocus() }
        keyboard?.show()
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
                    BasicText("New page title...", style = TextStyle(fontSize = 15.sp, color = colors.fgFaint))
                }
                inner()
            }
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface2)
                .clickable(enabled = text.isNotBlank()) { onFinish(text.trim()) }
                .padding(12.dp)
        ) {
            BasicText(
                "Create new page with title you typed in input above",
                style = TextStyle(fontSize = 15.sp, color = colors.fg)
            )
        }
    }
}
