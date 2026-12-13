package z.zndroid.MainPages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.DbManager
import z.zndroid.actions.enablePage
import z.zndroid.components.GlobalPopupManager
import z.zndroid.db.reads.DisabledPageRow
import z.zndroid.db.reads.getDisabledPages
import z.zndroid.sync.owner_of_interacting_with_server.menuTick
import z.zndroid.ui.theme.Label
import z.zndroid.ui.theme.LocalFeelColors
import kotlinx.coroutines.launch

/**
 * Dev-only list of every disabled page, debug route "disabled_pages". Reached from
 * Settings > Developer > Disabled Pages.
 *
 * Two boxes, split the way the mirror splits them: pages whose
 * `is_part_of_main_menu_page` is true, and the rest. A main-menu row carries an
 * open eye that enables the page again (`actions.enablePage`), which sends the
 * enable love letter and puts the row back in the menu. Rows outside the main
 * menu cannot be reached from any menu, so they are listed only.
 *
 * Refreshes on `menuTick`, so an enable made here and an enable that arrives
 * from another client both show up without leaving the page.
 *
 * e2e contract: title "Disabled Pages", back arrow text "←", the section headers
 * render as "MAIN MENU PAGES" / "OTHER PAGES" (Label uppercases), each main-menu
 * row's eye has content-desc "Enable <title>".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisabledPagesPage(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val syncTick by menuTick.collectAsState()
    var pages by remember { mutableStateOf(emptyList<DisabledPageRow>()) }
    var loadedOnce by remember { mutableStateOf(false) }
    var inFlight by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        try {
            DbManager.awaitReady()
            getDisabledPages()
                .onSuccess { pages = it }
                .onFailure { GlobalPopupManager.showError("Failed to load disabled pages: ${it.message}") }
        } catch (e: Exception) {
            GlobalPopupManager.showError("Failed to load disabled pages: ${e.message}")
        } finally {
            loadedOnce = true
        }
    }

    LaunchedEffect(syncTick) { refresh() }

    val mainMenuPages = pages.filter { it.isMainMenuPage }
    val otherPages = pages.filterNot { it.isMainMenuPage }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Disabled Pages") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Label("main menu pages")
            DisabledPagesBox(
                pages = mainMenuPages,
                emptyText = if (loadedOnce) "No disabled page is in the main menu." else "Loading…",
                onEnable = { row ->
                    if (inFlight != null) return@DisabledPagesBox
                    inFlight = row.pageId
                    scope.launch {
                        try {
                            enablePage(row.pageId).onFailure {
                                GlobalPopupManager.showError("Enable failed: ${it.message}")
                            }
                            refresh()
                        } catch (e: Exception) {
                            GlobalPopupManager.showError("Enable failed: ${e.message}")
                        } finally {
                            inFlight = null
                        }
                    }
                },
            )
            Label("other pages")
            DisabledPagesBox(
                pages = otherPages,
                emptyText = if (loadedOnce) "No disabled page outside the main menu." else "Loading…",
                onEnable = null,
            )
        }
    }
}

@Composable
private fun DisabledPagesBox(
    pages: List<DisabledPageRow>,
    emptyText: String,
    onEnable: ((DisabledPageRow) -> Unit)?,
) {
    val c = LocalFeelColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(c.surface2)
            .border(1.dp, c.border, RoundedCornerShape(10.dp))
            .padding(vertical = 4.dp),
    ) {
        if (pages.isEmpty()) {
            BasicText(
                emptyText,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                style = TextStyle(color = c.fgFaint, fontSize = 13.sp),
            )
        } else {
            pages.forEachIndexed { index, page ->
                if (index > 0) HorizontalDivider(color = c.border)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val title = if (page.title.isBlank()) "Untitled" else page.title
                    BasicText(
                        text = title,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                        style = TextStyle(
                            color = if (page.title.isBlank()) c.fgFaint else c.fg,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                    if (onEnable != null) {
                        EnableButton(
                            description = "Enable $title",
                            onClick = { onEnable(page) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Open eye. Same drawing as NavRow's [EyeButton] in its open state, same 48dp
 * touch box and line weight, so the two read as one control in two places.
 */
@Composable
private fun EnableButton(description: String, onClick: () -> Unit) {
    val colors = LocalFeelColors.current
    Box(
        Modifier
            .size(48.dp)
            .clickable(role = Role.Button) { onClick() }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val w = size.width * 0.8f
            val h = size.height * 0.5f
            val path = Path()
            path.moveTo(cx - w / 2f, cy)
            path.quadraticTo(cx, cy - h, cx + w / 2f, cy)
            path.quadraticTo(cx, cy + h, cx - w / 2f, cy)
            drawPath(path, color = colors.fgDim, style = Stroke(width = 1.6f * density))
            drawCircle(
                color = colors.fgDim,
                radius = 2.4.dp.toPx(),
                center = Offset(cx, cy),
            )
        }
    }
}