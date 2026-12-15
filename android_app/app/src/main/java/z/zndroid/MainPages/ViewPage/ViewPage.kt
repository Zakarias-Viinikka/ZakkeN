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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import z.zndroid.log.PageLoadTiming
import z.zndroid.log.ViewPageLogs
import z.zndroid.MainPages.special_menu.MarkerMenuHandles
import z.zndroid.MainPages.special_menu.MenuOption
import androidx.compose.foundation.layout.navigationBarsPadding
import z.zndroid.MainPages.special_menu.SpecialMenu
import z.zndroid.MainPages.special_menu.interceptDoubleTap
import z.zndroid.editor.TextMarker
import z.zndroid.editor.hasSelection
import z.zndroid.markdown_conversion.Cm
import z.zndroid.markdown_conversion.PageEditorHost
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.ui.viewinterop.AndroidView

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
    // The bubble's full-screen menu, and which screen the special menu should
    // open on (null = its keyword list; the bubble's "Link to page" sets it).
    var showBubbleMenu by remember { mutableStateOf(false) }
    var specialMenuStart by remember { mutableStateOf<MenuOption?>(null) }
    // The host page's `::` handles, toggled from the special menu's "drag
    // handles" row. Per page: the host WebView outlives every page, so a new
    // page has to push its own value (see the LaunchedEffect below).
    var showDragHandles by remember(pageId) { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    /**
     * Where a marker goes: the block the user last pointed at, and the caret
     * position read out of that editor when the button is pressed.
     *
     * Web copies its `last_edit` (block id + last reported caret) because its
     * menu's text field takes focus and its editors only report while focused.
     * Android has no `last_edit`: the caret is read live through the bridge,
     * which is the same read `insertWikilinkAtCursor` below already makes. A
     * CodeMirror keeps its selection across a blur, so the position is still
     * valid after the menu opens. The block half reuses ViewPage's existing
     * `focusedBlockId`, the same signal link insertion uses.
     *
     * Returns null after logging when there is no block or no editor answer;
     * the caller has already shown the popup.
     */
    suspend fun caretForMarker(): Pair<String, Int>? {
        val blockId = focusedBlockId
        if (blockId == null) {
            GlobalPopupManager.show("Click into a block first, then place the marker.")
            return null
        }
        // web's marker_target: a marker cannot be placed in a group title.
        val markerRow = session?.rows?.firstOrNull { it.blockId == blockId }
        if (markerRow != null && z.zndroid.editor.kindOf(markerRow) is z.zndroid.editor.RowKind.GroupStart) {
            GlobalPopupManager.show("A marker cannot be placed in a group title.")
            return null
        }
        val selection = Cm.getSelection(blockId)
        if (selection == null) {
            android.util.Log.e(
                "ViewPage",
                "err_msg=block $blockId never answered with its selection, so a marker was " +
                    "not placed, method=caretForMarker, file=MainPages/ViewPage/ViewPage.kt",
            )
            GlobalPopupManager.show("Could not read the caret, so the marker was not placed.")
            return null
        }
        val (anchor, head) = selection
        return blockId to minOf(anchor, head).coerceAtLeast(0)
    }

    fun placeMarker(which: Int) {
        coroutineScope.launch {
            val at = caretForMarker() ?: return@launch
            val currentSession = session ?: return@launch
            currentSession.setMarker(which, TextMarker(at.first, at.second))
            // Placing a marker closes the menu and puts the caret back where it
            // was, so the user can move to the other end and open the menu again
            // for the second one. Same as web's place_marker callbacks.
            showSpecialMenu = false
            focusAtPos(at.first, at.second)
        }
    }

    val markerHandles = MarkerMenuHandles(
        hasMarker1 = { session?.marker1 != null },
        hasMarker2 = { session?.marker2 != null },
        hasSelection = {
            val current = session
            current != null && hasSelection(current.marker1, current.marker2, current.rows)
        },
        placeMarker1 = { placeMarker(1) },
        placeMarker2 = { placeMarker(2) },
        clearMarkers = { session?.clearMarkers() },
        copySelection = { session?.let { mainForCopyingSelection(context, it) } },
        cutSelection = { session?.let { mainForCuttingSelection(context, it) } },
        deleteSelection = { session?.let { mainForDeletingSelection(it) } },
        groupSelection = {
            session?.groupFromMarkers()
            showSpecialMenu = false
        },
    )
    LaunchedEffect(showSpecialMenu, showBubbleMenu) {
        if (showBubbleMenu) keyboardController?.hide()
        if (showSpecialMenu) {
            // The special menu's search field raises the keyboard itself. The
            // page's WebView has to let go of Android focus first, or it keeps
            // the keyboard for itself.
            PageEditorHost.acquire(context).clearFocus()
        }
    }
    LaunchedEffect(showSpecialMenu) {
        if (!showSpecialMenu) specialMenuStart = null
    }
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
        PageLoadTiming.start(pageId)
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
            PageLoadTiming.mark("db_ready")
            val mirrorRows = getBlocksForPageOrdered(pageId).getOrThrow()
            PageLoadTiming.mark("rows_read")
            val blob = getPageBlob(pageId).getOrThrow()
            PageLoadTiming.mark("blob_read")
            val userId = StorageAccess.getUserId()
            val isMainMenu = isMainMenuPage(pageId)
            val boss = docFromSnapshot(blob, userId, pageId, System.currentTimeMillis().toString())
            PageLoadTiming.mark("doc_built")
            createdBoss = boss
            val newSession = PageSession(boss, pageId, isMainMenu, mirrorRows) {
                reloadToken++
            }
            PageLoadTiming.mark("session_ready")
            createdBoss = null

            if (newSession.rows.isEmpty()) {
                GlobalPopupManager.showError("Page $pageId has no blocks. Reload to try recovery.")
            } else if (newSession.rows.none { !it.isTitle && z.zndroid.editor.kindOf(it) is z.zndroid.editor.RowKind.Text }) {
                newSession.queueEmptyBody()
            }

            PageLoadTiming.expectBlocks(
                pageId,
                newSession.rows
                    .filter { z.zndroid.editor.kindOf(it) !is z.zndroid.editor.RowKind.GroupEnd }
                    .map { it.blockId }
            )
            session = newSession
            OpenPageRegistry.register(newSession)
            PageLoadTiming.mark("session_registered")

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
        PageLoadTiming.mark("loading_done")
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
                PageLoadTiming.mark("compose_content")
                // The page is ONE shared WebView holding every block's editor (see
                // PageEditorHost). Blocks are divs in it; this composable only
                // places the WebView and runs the per-block effects.
                val host = remember { PageEditorHost.acquire(context) }
                DisposableEffect(host) { onDispose { PageEditorHost.release(host) } }

                // The page's block order, top to bottom. The host page lays the
                // blocks out in normal document flow, so this is what puts them in
                // page order; a move re-lands instantly, because only the DOM
                // position changes. Reading `rows` here is what makes this scope
                // recompose on insert, delete and move.
                //
                // A SideEffect runs after the children's DisposableEffects in the
                // same apply pass, so this block's creates reach the page first;
                // the page handles either arrival order anyway.
                val orderIds = currentSession.rows.map { it.blockId }
                val lastPushedOrder = remember(currentSession) { mutableListOf<String>() }
                SideEffect {
                    if (orderIds != lastPushedOrder) {
                        lastPushedOrder.clear()
                        lastPushedOrder.addAll(orderIds)
                        Cm.setOrder(orderIds)
                    }
                }
                val pageScroll = remember { PageScroll() }

                // Handles are off when a page opens and only the special menu's
                // "drag handles" row turns them on.
                LaunchedEffect(showDragHandles) {
                    Cm.setShowHandles(showDragHandles)
                }

                // The group visuals: which blocks are hidden/collapsed, indented
                // as children, and what each group header's button says. Derived
                // from the rows' meta, so a local toggle, a group create/remove
                // and a remote meta change all land here. The host WebView
                // outlives every page, so a new page pushes its own flags.
                LaunchedEffect(currentSession) {
                    snapshotFlow {
                        z.zndroid.editor.groupRowVisuals(currentSession.rows)
                    }.collect { visuals ->
                        Cm.setGroupFlags(visuals)
                    }
                }

                // The other half of "a tap is the only thing that decides
                // whether the keyboard is up": a tap outside every block turns
                // it off. The page reports it; `Cm` calls this sink on Main.
                //
                // `keyboardController?.hide()` is not enough on its own: the
                // WebView may still hold Android focus, and a focus holder with
                // the IME hidden gets it back on the next layout pass. Dropping
                // the WebView's focus is what makes the hide stick.
                val tapOutsideSink = remember(host, keyboardController) {
                    {
                        keyboardController?.hide()
                        host.clearFocus()
                    }
                }
                DisposableEffect(host, tapOutsideSink) {
                    Cm.tapOutsideSink = tapOutsideSink
                    onDispose {
                        // A newer page may already have taken the sink over.
                        if (Cm.tapOutsideSink === tapOutsideSink) Cm.tapOutsideSink = null
                    }
                }

                Box(
                    modifier = Modifier
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                        .fillMaxSize()
                        .interceptDoubleTap { showSpecialMenu = true }
                ) {
                    AndroidView(
                        factory = {
                            PageLoadTiming.mark("android_view_mounted")
                            host
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    // The per-block composables draw nothing; they own each editor's
                    // registration, effects and menu.
                    Box(Modifier.size(0.dp)) {
                        currentSession.rows.forEach { row ->
                            key(row.blockId) {
                                EditableBlock(
                                    row = row,
                                    session = currentSession,
                                    host = host,
                                    pageScroll = pageScroll,
                                    onOpenPage = onOpenPage,
                                    onFocused = { focusedBlockId = row.blockId },
                                )
                            }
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

    fun deleteGroupAtCaret() {
        showSpecialMenu = false
        val currentSession = session
        val target = focusedBlockId ?: currentSession?.rows?.firstOrNull { !it.isTitle }?.blockId
        if (currentSession != null && target != null) {
            currentSession.deleteGroupAtCaret(target)
        } else {
            GlobalPopupManager.show("Click into a block first.")
        }
    }

    // Every bubble action closes the overlay first, so marker placement can read
    // the caret and put it back, exactly like the special menu does.
    fun runBubbleAction(action: BubbleAction) {
        showBubbleMenu = false
        when (action) {
            BubbleAction.Marker1 -> markerHandles.placeMarker1()
            BubbleAction.Marker2 -> markerHandles.placeMarker2()
            BubbleAction.ClearMarkers -> markerHandles.clearMarkers()
            BubbleAction.Copy -> markerHandles.copySelection()
            BubbleAction.Cut -> markerHandles.cutSelection()
            BubbleAction.Delete -> markerHandles.deleteSelection()
            BubbleAction.Group -> markerHandles.groupSelection()
            BubbleAction.LinkPage -> {
                specialMenuStart = MenuOption.LinkToExistingPage
                showSpecialMenu = true
            }
            BubbleAction.DragHandles -> showDragHandles = !showDragHandles
            BubbleAction.DeleteGroup -> deleteGroupAtCaret()
        }
    }

    fun bubbleActionEnabled(action: BubbleAction): Boolean = when (action) {
        BubbleAction.Copy,
        BubbleAction.Cut,
        BubbleAction.Delete,
        BubbleAction.Group -> markerHandles.hasSelection()
        else -> true
    }

    if (!isLoading && session != null && !showBubbleMenu) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .navigationBarsPadding()
                .padding(16.dp),
            contentAlignment = Alignment.BottomEnd,
        ) {
            ActionBubble(onClick = { showBubbleMenu = true })
        }
    }
    if (showBubbleMenu) {
        ActionBubbleOverlay(
            onDismiss = { showBubbleMenu = false },
            onRun = { runBubbleAction(it) },
            isEnabled = { bubbleActionEnabled(it) },
        )
    }

    if (showSpecialMenu) {
        SpecialMenu(
            initialOption = specialMenuStart,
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
            },
            markerHandles = markerHandles,
            onToggleDragHandles = { showDragHandles = !showDragHandles },
            onDeleteGroupAtCaret = { deleteGroupAtCaret() },
        )
    }
}