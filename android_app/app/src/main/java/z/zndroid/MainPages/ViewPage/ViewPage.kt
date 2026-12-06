package z.zndroid.MainPages.ViewPage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.SideEffect
import z.zndroid.cascade.CascadeColumn
import z.zndroid.cascade.PageCascade
import z.zndroid.ui.theme.LocalReducedMotion
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import rustlib.my_yrs_lib.docFromSnapshot
import z.zndroid.BuildConfig
import z.zndroid.DbManager
import z.zndroid.Storage.StorageAccess
import z.zndroid.components.GlobalPopupManager
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getPageBlob
import z.zndroid.db.reads.isMainMenuPage
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.editor.PageSession
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import z.zndroid.complex_state.page_input_queue.focusAtPos
import z.zndroid.complex_state.page_input_queue.focusAtStart
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.log.ViewPageLogs
import z.zndroid.MainPages.special_menu.SpecialMenu
import z.zndroid.MainPages.special_menu.interceptDoubleTap

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewPage(
    pageId: String,
    onBack: () -> Unit,
    onOpenAdminView: () -> Unit,
    onOpenPage: (String) -> Unit = {},
) {
    var session by remember { mutableStateOf<PageSession?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableStateOf(0) }
    var isLeaving by remember { mutableStateOf(false) }
    var focusedBlockId by remember(pageId) { mutableStateOf<String?>(null) }
    var showSpecialMenu by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(showSpecialMenu) {
        if (showSpecialMenu) {
            keyboardController?.hide()
        }
    }
    val scrollState = rememberScrollState()

    fun leavePage() {
        if (isLeaving) return
        isLeaving = true
        coroutineScope.launch {
            val result = session?.flush()
            if (result != null && result.isFailure) {
                isLeaving = false
                return@launch
            }
            onBack()
        }
    }

    LaunchedEffect(pageId, reloadToken) {
        ViewPageLogs.logPageInit(pageId)
        isLoading = true
        loadFailed = false

        // Flush the old session's queue, destroy its boss, and cancel its
        // batcher so nothing can be pushed against a dead yrs doc.
        session?.let { old ->
            OpenPageRegistry.unregister(old)
            // A doc that ran ahead of the db (see PageSession.docIsAheadOfTheDb)
            // must not have its queued edits written: they were computed against
            // text the db does not have. Drop them and rebuild from the db.
            if (old.docIsAheadOfTheDb) old.destroyWithoutFlush() else old.destroyAfterFlush()
        }
        session = null
        // If a previous ViewPage instance for this pageId just disposed
        // (e.g. activity recreation), wait for its flush to finish before
        // reading the DB.
        OpenPageRegistry.awaitPendingClose(pageId)

        var createdBoss: rustlib.my_yrs_lib.BossOfYrs? = null
        try {
            DbManager.awaitReady()
            val mirrorRows = getBlocksForPageOrdered(pageId).getOrThrow()
            val blob = getPageBlob(pageId).getOrThrow()
            val userId = StorageAccess.getUserId()
            val isMainMenu = isMainMenuPage(pageId)
            val boss = docFromSnapshot(blob, userId, pageId, System.currentTimeMillis().toString())
            createdBoss = boss
            val newSession = PageSession(boss, pageId, isMainMenu, mirrorRows) {
                reloadToken++
            }
            createdBoss = null

            if (newSession.rows.isEmpty()) {
                GlobalPopupManager.showError("Page $pageId has no blocks. Reload to try recovery.")
            } else if (newSession.rows.none { !it.isTitle }) {
                newSession.queueEmptyBody()
            }

            session = newSession
            OpenPageRegistry.register(newSession)

            if (newSession.rows.size == 2 && newSession.rows[1].textFieldValue.text.isEmpty()) {
                focusAtStart(newSession.rows[1].blockId)
            }
            ViewPageLogs.logPageLoadSuccess(pageId, newSession.rows.size)
        } catch (e: kotlinx.coroutines.CancellationException) {
            createdBoss?.let { runCatching { it.destroy() } }
            throw e
        } catch (e: Exception) {
            createdBoss?.let { runCatching { it.destroy() } }
            ViewPageLogs.logPageLoadError(pageId, e.message ?: "Unknown error")
            GlobalPopupManager.showError("Failed to load page: ${e.message}")
            loadFailed = true
        }
        isLoading = false
    }

    BackHandler { leavePage() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                coroutineScope.launch { session?.flush() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            session?.let {
                OpenPageRegistry.unregisterAndClose(it)
                session = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = { leavePage() }) {
                        Text("←")
                    }
                },
                actions = {
                    if (BuildConfig.DEBUG) {
                        TextButton(onClick = onOpenAdminView) {
                            Text("Admin")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        val currentSession = session
        when {
            isLoading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            currentSession == null -> Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
                    .fillMaxSize()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("Could not load this page.")
                TextButton(onClick = { leavePage() }) { Text("Back") }
            }
            else -> {
                // Cascade engine (invisible foundation): positions every block, so
                // inserts/deletes/moves make the blocks below fall into place.
                val cascade = remember(currentSession) { PageCascade() }
                val reduced = LocalReducedMotion.current
                DisposableEffect(cascade) { onDispose { cascade.close() } }
                LaunchedEffect(cascade) { cascade.controller.runFrames() }
                LaunchedEffect(cascade, reduced) { cascade.controller.setReduced(reduced) }

                // Live blocks plus ghosts (deleted blocks playing their drop animation).
                val entries = buildPageEntries(currentSession)
                SideEffect { cascade.sync(entries.map { it.key }) }
                val byId = entries.associateBy { cascade.idOf(it.key) }
                val pageScroll = remember(cascade, scrollState) { PageScroll(scrollState, cascade) }

                Column(
                    modifier = Modifier
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                        .fillMaxSize()
                        .interceptDoubleTap { showSpecialMenu = true }
                        .verticalScroll(scrollState)
                        .padding(16.dp)
                ) {
                    CascadeColumn(
                        controller = cascade.controller,
                        blockIds = entries.map { cascade.idOf(it.key) },
                    ) { id ->
                        when (val entry = byId[id]) {
                            is PageListEntry.Real -> EditableBlock(
                                row = entry.row,
                                index = entry.rowIndex,
                                session = currentSession,
                                pageScroll = pageScroll,
                                onOpenPage = onOpenPage,
                                onFocused = { focusedBlockId = entry.row.blockId },
                            )
                            is PageListEntry.Ghost -> GhostBlock(
                                ghost = entry.ghost,
                                onDone = { currentSession.removeGhost(entry.ghost) }
                            )
                            null -> {}
                        }
                    }
                }
            }
        }
    }
    // Written the way web's main_for_inserting_link_to_existing_page.rs writes it:
    // compute the new text, push the edit, update the block, then ask for the
    // caret. Nothing writes into the editor directly — the reconcile rule carries
    // the new text in, and the queue places the caret.
    suspend fun insertWikilinkAtCursor(
        currentSession: PageSession,
        blockId: String,
        linkText: String,
    ) {
        val handle = z.zndroid.complex_state.page_input_queue.getEditorHandle(blockId)
        val caller = plexgetPageInputQueueCallerHandle()
        if (handle == null || caller == null) {
            android.util.Log.e(
                "ViewPage",
                "err_msg=block $blockId has no editor handle, so the link was not inserted, " +
                    "method=insertWikilinkAtCursor, file=MainPages/ViewPage/ViewPage.kt",
            )
            return
        }
        val currentText = handle.currentText()
        if (currentText == null) {
            android.util.Log.e(
                "ViewPage",
                "err_msg=block $blockId never answered with its text, so the link was not " +
                    "inserted, method=insertWikilinkAtCursor, " +
                    "file=MainPages/ViewPage/ViewPage.kt",
            )
            return
        }
        val selection = handle.selection()
        if (selection == null) {
            android.util.Log.e(
                "ViewPage",
                "err_msg=block $blockId never answered with its selection, so the link was not " +
                    "inserted, method=insertWikilinkAtCursor, " +
                    "file=MainPages/ViewPage/ViewPage.kt",
            )
            return
        }
        val (anchor, head) = selection
        val lo = minOf(anchor, head).coerceIn(0, currentText.length)
        val hi = maxOf(anchor, head).coerceIn(0, currentText.length)
        val newText = currentText.substring(0, lo) + linkText + currentText.substring(hi)
        val caret = lo + linkText.length

        val idx = currentSession.rows.indexOfFirst { it.blockId == blockId }
        if (idx < 0) {
            android.util.Log.e(
                "ViewPage",
                "err_msg=block $blockId is not in the session, so the link was not inserted, " +
                    "method=insertWikilinkAtCursor, file=MainPages/ViewPage/ViewPage.kt",
            )
            return
        }
        currentSession.onInput(idx, TextFieldValue(newText, selection = TextRange(caret)))
        caller.pushReconcileBlockWithContent(blockId, 0)
        focusAtPos(blockId, caret)
    }

    if (showSpecialMenu) {
        SpecialMenu(
            onDismiss = { showSpecialMenu = false },
            onFinishLinkingToExistingPage = { match ->
                val target = focusedBlockId
                    ?: session?.rows?.firstOrNull { !it.isTitle }?.blockId
                val currentSession = session
                if (target != null && currentSession != null) {
                    coroutineScope.launch {
                        insertWikilinkAtCursor(
                            currentSession,
                            target,
                            "[[${match.title}|${match.pageId}]]",
                        )
                    }
                }
                showSpecialMenu = false
            }
        )
    }
}