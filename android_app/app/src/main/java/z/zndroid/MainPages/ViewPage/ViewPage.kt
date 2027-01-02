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
import z.zndroid.complex_state.page_input_queue.focusAtPos
import z.zndroid.complex_state.page_input_queue.ReceivingInput
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import z.zndroid.complex_state.page_input_queue.focusAtStart
import z.zndroid.log.PageLoadTiming
import z.zndroid.log.ViewPageLogs
import z.zndroid.MainPages.special_menu.MarkerMenuHandles
import z.zndroid.MainPages.special_menu.MenuOption
import androidx.compose.foundation.layout.navigationBarsPadding
import z.zndroid.MainPages.special_menu.SpecialMenu
import z.zndroid.MainPages.special_menu.interceptDoubleTap
import z.zndroid.MainPages.special_menu.trackWhetherTouched
import z.zndroid.editor.hasSelection
import z.zndroid.markdown_conversion.Cm
import z.zndroid.markdown_conversion.PageEditorHost
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.fillMaxWidth
import z.zndroid.keyboard.LanguageSettings
import z.zndroid.keyboard.LocalSuggestionEngine
import z.zndroid.keyboard.findCurrentWord
import z.zndroid.keyboard.loadKeyboardLanguageSettings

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
    val suggestionEngine = remember { LocalSuggestionEngine() }

    fun placeMarker(which: Int) {
        coroutineScope.launch {
            val currentSession = session ?: return@launch
            val at = mainForPlacingAMarkerAtTheCaretInTheFocusedBlock(
                which,
                currentSession,
                focusedBlockId,
            ) ?: return@launch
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
    // The in-app keyboard: there is no system IME on the editor any more, so
    // there are no IME insets to watch. The keyboard's visibility is
    // ReceivingInput.isVisible alone.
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

    // The editors are never focused (the app owns the caret), so follow the
    // block ReceivingInput names. When it names none, keep the last one.
    val tappedBlockId = ReceivingInput.current()
    LaunchedEffect(tappedBlockId) {
        if (tappedBlockId != null) focusedBlockId = tappedBlockId
    }

    // The keyboard never carries over from one page to another.
    DisposableEffect(pageId) {
        ReceivingInput.turnOff()
        z.zndroid.complex_state.page_input_queue.SelectionPopup.hide()
        onDispose {
            ReceivingInput.turnOff()
            z.zndroid.complex_state.page_input_queue.SelectionPopup.hide()
        }
    }
    // A late tap from the previous page must not bring it back.
    LaunchedEffect(session, ReceivingInput.current()) {
        val blockId = ReceivingInput.current() ?: return@LaunchedEffect
        val rows = session?.rows ?: return@LaunchedEffect
        if (rows.none { it.blockId == blockId }) ReceivingInput.turnOff()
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

            /*if (newSession.rows.size == 2 && newSession.rows[1].textFieldValue.text.isEmpty()) {
                focusAtStart(newSession.rows[1].blockId)
            }*/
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

    BackHandler {
        // Back hides the keyboard first; a second Back leaves the page.
        if (ReceivingInput.isVisible) {
            ReceivingInput.turnOff()
            z.zndroid.complex_state.page_input_queue.SelectionPopup.hide()
        } else {
            leavePage()
        }
    }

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

                // The app-owned caret (a CM decoration) is drawn only in the
                // block ReceivingInput names. Moving it there: old block off,
                // new block on.
                LaunchedEffect(host) {
                    var shown: String? = null
                    snapshotFlow { ReceivingInput.current() }.collect { now ->
                        val previous = shown
                        if (previous != null && previous != now) Cm.setAppOwnedInput(previous, false)
                        if (now != null) Cm.setAppOwnedInput(now, true)
                        shown = now
                    }
                }

                val keyboardLanguages = remember { mutableStateOf<LanguageSettings?>(null) }
                LaunchedEffect(Unit) {
                    keyboardLanguages.value = loadKeyboardLanguageSettings()
                }
                if (!isLoading) {
                    LaunchedEffect(ReceivingInput.current()) {
                        // A tap on a block clears any word selection.
                        if (!ReceivingInput.isVisible) {
                            z.zndroid.complex_state.page_input_queue.SelectionPopup.hide()
                        }
                    }
                }

                var keyboardIsTouched by remember { mutableStateOf(false) }
                Column(
                    modifier = Modifier
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .interceptDoubleTap(isIgnored = { keyboardIsTouched }) {
                                showSpecialMenu = true
                            }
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
                                        onOpenPage = onOpenPage,
                                        onFocused = { focusedBlockId = row.blockId },
                                    )
                                }
                            }
                        }
                        if (!ReceivingInput.isVisible && z.zndroid.complex_state.page_input_queue.SelectionPopup.selection != null) {
                            SelectionActionBar(
                                hasSelection = true,
                                floating = true,
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                                onCopy = { coroutineScope.launch { mainForCopyingAppSelection(context) } },
                                onCut = { coroutineScope.launch { mainForCuttingAppSelection(context) } },
                                onPaste = { coroutineScope.launch { mainForPasting(context) } },
                                onSelectAll = { coroutineScope.launch { mainForSelectingAllInTheBlock() } },
                            )
                        }

                    }
                    if (ReceivingInput.isVisible) {
                        val settings = keyboardLanguages.value ?: LanguageSettings()
                        val receivingBlockId = ReceivingInput.current()
                        val currentRow = session?.rows?.firstOrNull { it.blockId == receivingBlockId }
                        val currentField = currentRow?.textFieldValue ?: androidx.compose.ui.text.input.TextFieldValue()
                        val currentWord = remember(currentField) { currentField.findCurrentWord() }
                        val suggestions = remember(currentField, currentWord) {
                            if (receivingBlockId != null) suggestionEngine.getSuggestions(currentField, currentWord)
                            else emptyList()
                        }
                        Box(Modifier.trackWhetherTouched { keyboardIsTouched = it }) {
                            z.zndroid.keyboard.Keyboard(
                                onInput = { input ->
                                    val blockId = ReceivingInput.current()
                                    if (blockId == null) {
                                        android.util.Log.i(
                                            "ViewPage",
                                            "keyboard input dropped: no receiving block, " +
                                                "method=onInput, file=MainPages/ViewPage/ViewPage.kt",
                                        )
                                    } else {
                                        z.zndroid.complex_state.page_input_queue.SelectionPopup.hide()
                                        if (input is z.zndroid.keyboard.KeyboardInput.TypedText) {
                                            if (input.text.contains(" ") || input.text.contains("\n")) {
                                                val prevWord = currentWord?.word
                                                    ?: suggestionEngine.getPreviousWord(currentField.text, currentField.selection.start)
                                                if (prevWord != null) {
                                                    suggestionEngine.learnWord(prevWord)
                                                }
                                            }
                                        }
                                        z.zndroid.keyboard.sendKeyboardInput(blockId, input)
                                    }
                                },
                                languages = settings.cycle,
                                suggestions = suggestions,
                                onSuggestionClick = { suggestion ->
                                    val blockId = ReceivingInput.current()
                                    if (blockId != null) {
                                        val word = currentWord
                                        val prevWord = word?.word
                                            ?: suggestionEngine.getPreviousWord(currentField.text, currentField.selection.start)
                                        suggestionEngine.learnWord(suggestion, prevWord)
                                        if (word != null) {
                                            z.zndroid.keyboard.sendKeyboardInput(
                                                blockId,
                                                z.zndroid.keyboard.KeyboardInput.ReplaceWord(
                                                    targetWord = word.word,
                                                    replacement = suggestion,
                                                ),
                                            )
                                        } else {
                                            z.zndroid.keyboard.sendKeyboardInput(
                                                blockId,
                                                z.zndroid.keyboard.KeyboardInput.TypedText("$suggestion "),
                                            )
                                        }
                                    }
                                },
                                hasSelection = z.zndroid.complex_state.page_input_queue.SelectionPopup.selection != null,
                                onCopy = { coroutineScope.launch { mainForCopyingAppSelection(context) } },
                                onCut = { coroutineScope.launch { mainForCuttingAppSelection(context) } },
                                onPaste = { coroutineScope.launch { mainForPasting(context) } },
                                onSelectAll = { coroutineScope.launch { mainForSelectingAllInTheBlock() } },
                                onMenu = { showBubbleMenu = true },
                            )
                        }
                    }
                }
            }
        }
    }
    fun deleteGroupAtCaret() {
        showSpecialMenu = false
        mainForDeletingTheGroupAtTheCaret(session, focusedBlockId)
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
        // The bubble rides above the in-app keyboard when it is up (the system
        // IME never is on this page, so no imePadding).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = if (ReceivingInput.isVisible) z.zndroid.keyboard.KEYBOARD_HEIGHT else 0.dp)
                .navigationBarsPadding()
                .padding(16.dp),
            contentAlignment = Alignment.BottomEnd,
        ) {
            if (!ReceivingInput.isVisible) ActionBubble(onClick = { showBubbleMenu = true })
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
                        mainForInsertingALinkToAnExistingPageAtTheCaret(
                            currentSession,
                            target,
                            match.pageId,
                        )
                    }
                }
                showSpecialMenu = false
            },
            onFinishLinkingToNewPage = { title ->
                val target = focusedBlockId
                    ?: session?.rows?.firstOrNull { !it.isTitle }?.blockId
                val currentSession = session
                showSpecialMenu = false
                if (target != null && currentSession != null) {
                    coroutineScope.launch {
                        // Web's cb_link_to_new_page: close the menu, create the page
                        // outside the menu (is_main_menu_page false), then insert the
                        // link to it. A failed create shows a popup instead.
                        z.zndroid.actions.createNewPage(title, isMainMenuPage = false).fold(
                            onSuccess = { pageId ->
                                mainForInsertingAWikilinkAtTheCaret(
                                    currentSession,
                                    target,
                                    "[[PageNav|$pageId]]",
                                )
                            },
                            onFailure = { error ->
                                GlobalPopupManager.show("Error creating page: ${error.message}")
                            }
                        )
                    }
                }
            },
            markerHandles = markerHandles,
            onToggleDragHandles = { showDragHandles = !showDragHandles },
            onDeleteGroupAtCaret = { deleteGroupAtCaret() },
        )
    }
}
