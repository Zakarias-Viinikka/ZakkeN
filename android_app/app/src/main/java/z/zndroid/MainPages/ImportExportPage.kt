package z.zndroid.MainPages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import z.zndroid.components.GlobalPopupManager
import z.zndroid.importexport.ImportOutcome
import z.zndroid.importexport.exportLocalData
import z.zndroid.importexport.importLocalData
import z.zndroid.importexport.readUri
import z.zndroid.importexport.writeUri
import z.zndroid.ui.theme.Label
import z.zndroid.ui.theme.LocalFeelColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local export/import, debug-only route "import_export". Reached from
 * Settings > Developer > Import / Export.
 *
 * Design (Android-only, see INVENTED_ON_ANDROID.md "2026-11-30 local export/import"):
 *  - Export writes ONE JSON file via SAF ACTION_CREATE_DOCUMENT. No server
 *    contact, no zip on the server's disk.
 *  - Import reads ONE JSON file via SAF ACTION_OPEN_DOCUMENT, wipes every
 *    local page, rebuilds each from the file, and leaves the app gated in
 *    NeedsReconcile so the user must reconcile back to the server.
 *
 * e2e contract: title "Import / Export"; rows "Export…" and "Import…":
 * the ellipsis is part of the text so the labels stay unique against the
 * page title in a logcat dump.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportExportPage(onBack: () -> Unit) {
    val colors = LocalFeelColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var busy by remember { mutableStateOf(false) }
    var confirmingImport by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val bytes = exportLocalData().getOrThrow()
                writeUri(context, uri, bytes)
                status = "Exported ${bytes.size} bytes"
            } catch (e: Exception) {
                GlobalPopupManager.showError("Export failed: ${e.message ?: e}")
                status = "Export failed"
            } finally {
                busy = false
            }
        }
    }

    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        status = null
        scope.launch {
            try {
                val bytes = readUri(context, uri)
                when (val outcome = importLocalData(bytes)) {
                    is ImportOutcome.Success -> {
                        status = "Imported ${outcome.pageCount} page(s). Sync paused — reconcile from Settings > Recovery."
                        GlobalPopupManager.show(
                            "Imported ${outcome.pageCount} page(s). Open Recovery to reconcile with the server."
                        )
                    }
                    is ImportOutcome.ParseFailure -> {
                        GlobalPopupManager.showError("Import refused: ${outcome.reason}")
                        status = "Refused: ${outcome.reason}"
                    }
                    is ImportOutcome.Failed -> {
                        GlobalPopupManager.showError("Import failed: ${outcome.reason}")
                        status = "Failed: ${outcome.reason}"
                    }
                    ImportOutcome.PagesOpen -> {
                        GlobalPopupManager.showError(
                            "Close the open page before importing. Importing while a page is open would leave its edits queued against the old lineage."
                        )
                        status = "Refused: a page is open"
                    }
                }
            } catch (e: Exception) {
                GlobalPopupManager.showError("Import failed: ${e.message ?: e}")
                status = "Failed: ${e.message ?: e}"
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import / Export") },
                navigationIcon = { IconButton(onClick = { if (!busy) onBack() }) { Text("←") } }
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
            Label("local data")

            ImportExportRow(
                title = "Export…",
                description = "Write every non-disabled page to one JSON file on this device.",
                enabled = !busy,
                onClick = {
                    val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date())
                    saveLauncher.launch("zakken_export_$stamp.json")
                },
            )
            ImportExportRow(
                title = "Import…",
                description = "Replace local pages with a JSON file. Sync pauses until you reconcile.",
                enabled = !busy,
                onClick = { confirmingImport = true },
            )

            if (busy) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            status?.let {
                BasicText(
                    it,
                    modifier = Modifier.padding(top = 12.dp),
                    style = TextStyle(color = colors.fgDim, fontSize = 13.sp),
                )
            }
        }
    }

    if (confirmingImport) {
        AlertDialog(
            onDismissRequest = { confirmingImport = false },
            title = { Text("Import?") },
            text = {
                Text(
                    "Every page and unsent edit on this device is deleted, then the file is loaded. " +
                        "Sync stops until you reconcile from Settings > Recovery."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingImport = false
                    openLauncher.launch(arrayOf("application/json"))
                }) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingImport = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ImportExportRow(
    title: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalFeelColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(c.surface2)
            .border(1.dp, c.border, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            title,
            style = TextStyle(
                color = if (enabled) c.fg else c.fgFaint,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
        BasicText(
            description,
            modifier = Modifier.clearAndSetSemantics { },
            style = TextStyle(color = c.fgFaint, fontSize = 12.sp),
        )
    }
}
