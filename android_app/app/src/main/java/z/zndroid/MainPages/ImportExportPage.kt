package z.zndroid.MainPages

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import rustlib.server_link.ExportZipInfo
import z.zndroid.components.GlobalPopupManager
import z.zndroid.importexport.ImportOutcome
import z.zndroid.importexport.importPagesFromExportZip
import z.zndroid.sync.owner_of_interacting_with_server.ConnState
import z.zndroid.sync.owner_of_interacting_with_server.connState
import z.zndroid.sync.owner_of_interacting_with_server.currentLink
import z.zndroid.ui.theme.Label
import z.zndroid.ui.theme.LocalFeelColors

/**
 * Server-driven import/export, mirror of web's /imp_or_export page. Route
 * "import_export", reached from Settings > Import / Export.
 *
 *  - Export sends Request::Export; the server zips every enabled page into
 *    its Downloads folder.
 *  - The zip list comes from Request::ListExportZips (asked when the socket
 *    is Connected and again after an export).
 *  - Import sends the picked zip's server path; the server hands the pages
 *    over batch by batch and the importer wipes and rebuilds them locally,
 *    ending gated in NeedsReconcile until the user reconciles back.
 *
 * e2e contract: title "Import / Export"; rows "Export All Pages" and
 * "Import Selected Zip".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportExportPage(onBack: () -> Unit) {
    val colors = LocalFeelColors.current
    val scope = rememberCoroutineScope()
    val conn by connState.collectAsState()

    var zips by remember { mutableStateOf<List<ExportZipInfo>>(emptyList()) }
    var chosenPath by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var reloadZips by remember { mutableStateOf(0) }

    suspend fun refreshZips() {
        val link = currentLink() ?: return
        try {
            val listed = link.listExportZips()
            zips = listed
            if (chosenPath != null && listed.none { it.path == chosenPath }) chosenPath = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GlobalPopupManager.showError("Couldn't list export zips: ${e.message ?: e}")
        }
    }

    LaunchedEffect(conn, reloadZips) {
        if (conn == ConnState.Connected) refreshZips()
    }

    fun startExport() {
        if (busy) return
        busy = true
        status = "Started export..."
        scope.launch {
            try {
                val link = currentLink() ?: throw IllegalStateException("not connected")
                link.exportAllPages()
                status = "Export saved to Downloads folder"
                GlobalPopupManager.show("Export saved to Downloads folder")
                reloadZips++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Export failed"
                GlobalPopupManager.showError("Export failed: ${e.message ?: e}")
            } finally {
                busy = false
            }
        }
    }

    fun startImport() {
        if (busy) return
        val zipPath = chosenPath
        if (zipPath == null) {
            GlobalPopupManager.show("Pick an export zip to import")
            return
        }
        busy = true
        status = "Started import..."
        scope.launch {
            try {
                val link = currentLink() ?: throw IllegalStateException("not connected")
                when (val outcome = importPagesFromExportZip(link, zipPath)) {
                    is ImportOutcome.Success -> {
                        status = "Imported ${outcome.pageCount} page(s). Sync paused — reconcile from Settings > Recovery."
                        GlobalPopupManager.show(
                            "Import done, you are out of sync with the server. Open Recovery to reconcile."
                        )
                    }
                    is ImportOutcome.Failed -> {
                        status = "Import failed"
                        GlobalPopupManager.showError("Import failed: ${outcome.reason}")
                    }
                    ImportOutcome.PagesOpen -> {
                        status = "Refused: a page is open"
                        GlobalPopupManager.showError(
                            "Close the open page before importing. Importing while a page is open would leave its edits queued against the old lineage."
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Import failed"
                GlobalPopupManager.showError("Import failed: ${e.message ?: e}")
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
            Label("export")
            ImportExportRow(
                title = "Export All Pages",
                description = "Zip every enabled page into the server's Downloads folder.",
                enabled = !busy && conn == ConnState.Connected,
                onClick = { startExport() },
            )

            Label("import")
            BasicText(
                "Pick an export zip",
                style = TextStyle(color = colors.fgDim, fontSize = 13.sp),
            )
            if (zips.isEmpty()) {
                BasicText(
                    "No export zips on the server.",
                    style = TextStyle(color = colors.fgFaint, fontSize = 13.sp),
                )
            } else {
                for (zip in zips) {
                    ZipRow(
                        fileName = zip.fileName,
                        selected = zip.path == chosenPath,
                        enabled = !busy,
                        onClick = { chosenPath = zip.path },
                    )
                }
            }
            ImportExportRow(
                title = "Import Selected Zip",
                description = "Replace local pages with the picked zip. Sync pauses until you reconcile.",
                enabled = !busy && chosenPath != null,
                onClick = { startImport() },
            )

            if (busy) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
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
}

@Composable
private fun ZipRow(
    fileName: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalFeelColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) c.accentSoft else c.surface2)
            .border(1.dp, if (selected) c.accentLine else c.border, RoundedCornerShape(10.dp))
            .clickable(role = Role.RadioButton, enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        BasicText(
            fileName,
            style = TextStyle(
                color = if (enabled) c.fg else c.fgFaint,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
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