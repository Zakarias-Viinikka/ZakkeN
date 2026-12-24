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
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import z.zndroid.components.GlobalPopupManager
import z.zndroid.embed.recalcAllPages
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.BuildConfig
import z.zndroid.ui.theme.Label
import z.zndroid.ui.theme.LocalFeelColors

/**
 * Settings page, opened by the cog in the main menu (route "settings").
 *
 * Real full-screen page (the lab's SettingsModalLab is a fixed 700x560dp mock and
 * does not fit a phone, so only its look is reused). Import / Export is always
 * visible (it is the Android counterpart of web's /imp_or_export page). The
 * Developer section is debug builds only: Recovery, Database Inspector, Dev Tools,
 * Reset world, Disabled Pages. These used to be text buttons at the bottom of NavPage.
 *
 * e2e contract: the cog has content-desc "Settings" (see CogButton), the Developer
 * header renders as "DEVELOPER" (Label uppercases), rows have the exact texts
 * "Recovery", "Database Inspector", "Dev Tools", "Reset world", "Import / Export",
 * "Disabled Pages", back arrow text is "←".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(
    onBack: () -> Unit,
    onOpenRecovery: () -> Unit,
    onOpenDbInspector: () -> Unit,
    onOpenTests: () -> Unit,
    onOpenImportExport: () -> Unit = {},
    onOpenDisabledPages: () -> Unit = {},
    onResetWorld: () -> Unit = {},
) {
    val colors = LocalFeelColors.current
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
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
            Label("data")
            SettingsRow(
                title = "Import / Export",
                description = "Export every page to the server, or import an export zip.",
                onClick = onOpenImportExport,
            )

            Label("keyboard")
            KeyboardLanguageSection()

            if (BuildConfig.DEBUG) {
                Label("developer")
                SettingsRow(
                    title = "Recovery",
                    description = "Fix sync when this phone and the server disagree.",
                    onClick = onOpenRecovery,
                )
                SettingsRow(
                    title = "Database Inspector",
                    description = "Browse the local tables and schema.",
                    onClick = onOpenDbInspector,
                )
                SettingsRow(
                    title = "Dev Tools",
                    description = "Run the built-in checks and test actions.",
                    onClick = onOpenTests,
                )
                SettingsRow(
                    title = "Reset world",
                    description = "Wipe the server, seed its three pages and reset every connected client.",
                    onClick = onResetWorld,
                )
                SettingsRow(
                    title = "Disabled Pages",
                    description = "List every page that is hidden from the menu.",
                    onClick = onOpenDisabledPages,
                )
                SettingsRow(
                    title = "Recalc all pages",
                    description = "Recompute the embedding of every page for semantic search.",
                    onClick = {
                        GlobalPopupManager.show("started recalc")
                        scope.launch(Dispatchers.IO) {
                            recalcAllPages().fold(
                                onSuccess = { GlobalPopupManager.show("recalc all pages done") },
                                onFailure = { e ->
                                    GlobalPopupManager.showError("recalc all pages failed: ${e.message}")
                                },
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsRow(title: String, description: String, onClick: () -> Unit) {
    val c = LocalFeelColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(c.surface2)
            .border(1.dp, c.border, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            title,
            style = TextStyle(color = c.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
        )
        // Semantics cleared so the merged clickable node's text is exactly the title
        // (e2e finds the row by @text).
        BasicText(
            description,
            modifier = Modifier.clearAndSetSemantics { },
            style = TextStyle(color = c.fgFaint, fontSize = 12.sp),
        )
    }
}

/**
 * The in-app keyboard's languages: which are favourites (the language key cycles
 * them) and which one the keyboard opens with. Persisted in key_value_storage.
 */
@Composable
private fun KeyboardLanguageSection() {
    val c = LocalFeelColors.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf<z.zndroid.keyboard.LanguageSettings?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        settings = z.zndroid.keyboard.loadKeyboardLanguageSettings()
    }
    val current = settings ?: return
    for (language in z.zndroid.keyboard.Language.entries) {
        val favourite = language in current.favourites
        val isDefault = language == current.default
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(c.surface2)
                .border(1.dp, c.border, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BasicText(
                "${language.name}${if (isDefault) "  (default)" else ""}",
                style = TextStyle(color = c.fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BasicText(
                    if (favourite) "Favourite: on" else "Favourite: off",
                    modifier = Modifier.clickable {
                        val next = current.withFavourite(language, !favourite)
                        settings = next
                        scope.launch { z.zndroid.keyboard.saveKeyboardLanguageSettings(next) }
                    },
                    style = TextStyle(color = c.fgDim, fontSize = 13.sp),
                )
                BasicText(
                    "Make default",
                    modifier = Modifier.clickable {
                        val next = current.withDefault(language)
                        settings = next
                        scope.launch { z.zndroid.keyboard.saveKeyboardLanguageSettings(next) }
                    },
                    style = TextStyle(color = c.fgDim, fontSize = 13.sp),
                )
            }
        }
    }
}

/** Cog wheel for the main menu top bar. content-desc "Settings" is what e2e taps. */
@Composable
fun CogButton(onClick: () -> Unit) {
    val c = LocalFeelColors.current
    Box(
        Modifier
            .size(48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Settings" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val stroke = 1.6.dp.toPx()
            drawCircle(
                color = c.fgDim,
                radius = size.width * 0.27f,
                center = Offset(cx, cy),
                style = Stroke(width = stroke),
            )
            drawCircle(color = c.fgDim, radius = size.width * 0.08f, center = Offset(cx, cy))
            for (i in 0 until 8) {
                val a = (i * Math.PI / 4.0).toFloat()
                val cosA = kotlin.math.cos(a)
                val sinA = kotlin.math.sin(a)
                val inner = size.width * 0.34f
                val outer = size.width * 0.46f
                drawLine(
                    color = c.fgDim,
                    start = Offset(cx + cosA * inner, cy + sinA * inner),
                    end = Offset(cx + cosA * outer, cy + sinA * outer),
                    strokeWidth = stroke * 1.6f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** Magnifier for the main menu top bar, left of the cog. content-desc "Search". */
@Composable
fun SearchButton(onClick: () -> Unit) {
    val c = LocalFeelColors.current
    Box(
        Modifier
            .size(48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Search" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val stroke = 1.8.dp.toPx()
            val radius = size.width * 0.28f
            val cx = size.width * 0.42f
            val cy = size.height * 0.42f
            drawCircle(
                color = c.fgDim,
                radius = radius,
                center = Offset(cx, cy),
                style = Stroke(width = stroke),
            )
            drawLine(
                color = c.fgDim,
                start = Offset(cx + radius * 0.72f, cy + radius * 0.72f),
                end = Offset(size.width * 0.86f, size.height * 0.86f),
                strokeWidth = stroke * 1.3f,
                cap = StrokeCap.Round,
            )
        }
    }
}
