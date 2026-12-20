package z.zndroid.MainPages

import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay
import z.zndroid.db.reads.MenuPageRow
import z.zndroid.ui.theme.Btn
import z.zndroid.ui.theme.LocalFeelColors

/**
 * Port of web's EditTitleMenu: the edit-page popup opened by the pen on web and
 * by holding the title on Android. Title field (starting text goes in once, the
 * field is the user's after that; every input calls [onTitleChange]), then
 * "Remove from menu" and "Delete page"; tapping the scrim or "Cancel" closes it.
 */
@Composable
fun EditPageMenu(
    target: MenuPageRow,
    onTitleChange: (String) -> Unit,
    onRemoveFromMenu: () -> Unit,
    onDeletePage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalFeelColors.current
    key(target.pageId) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val view = LocalView.current
            val keyboardController = LocalSoftwareKeyboardController.current
            val focusRequester = remember { FocusRequester() }

            LaunchedEffect(Unit) {
                (view.parent as? DialogWindowProvider)?.window?.let { window ->
                    window.setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    )
                    window.setDimAmount(0f)
                }
                delay(200)
                focusRequester.requestFocus()
                keyboardController?.show()
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.bgDeep.copy(alpha = 0.55f))
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onDismiss() })
                    },
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.padding(top = 80.dp)) {
                    Column(
                        Modifier
                            .fillMaxWidth(0.9f)
                            .widthIn(max = 480.dp)
                            .pointerInput(Unit) { detectTapGestures { } }
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surface2)
                            .border(1.dp, colors.borderStrong, RoundedCornerShape(14.dp))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        BasicText(
                            "Edit Page",
                            style = TextStyle(
                                color = colors.fgFaint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                            ),
                        )

                        var text by remember {
                            mutableStateOf(if (target.isUntitled) "" else target.title)
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = {
                                text = it
                                onTitleChange(it)
                            },
                            singleLine = true,
                            textStyle = TextStyle(color = colors.fg, fontSize = 15.sp),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier
                                .focusRequester(focusRequester)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.surface1)
                                .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                        )

                        Btn("Remove from menu", Modifier.fillMaxWidth(), onClick = onRemoveFromMenu)
                        Btn("Delete page", Modifier.fillMaxWidth(), onClick = onDeletePage)
                        Btn("Cancel", Modifier.fillMaxWidth(), onClick = onDismiss)
                    }
                }
            }
        }
    }
}
