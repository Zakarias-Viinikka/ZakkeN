package z.zndroid.MainPages.ViewPage

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

import z.zndroid.complex_state.page_input_queue.EditorHandle
import z.zndroid.complex_state.page_input_queue.EditorHandleToken
import z.zndroid.complex_state.page_input_queue.KeyModifiers
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.complex_state.page_input_queue.focusStay
import z.zndroid.complex_state.page_input_queue.registerEditorHandle
import z.zndroid.complex_state.page_input_queue.unregisterEditorHandleIfStillMine
import z.zndroid.complex_state.plexgetEditingLockedFlow
import z.zndroid.editor.BlockRow
import z.zndroid.editor.E2eEditorRegistry
import z.zndroid.editor.PageSession
import z.zndroid.editor.RowKind
import z.zndroid.editor.hiddenInCollapsedGroup
import z.zndroid.editor.kindOf
import z.zndroid.editor.overlayForBlock
import z.zndroid.db.reads.getTitlesForPageIds
import z.zndroid.log.PageLoadTiming
import z.zndroid.markdown_conversion.Cm
import z.zndroid.markdown_conversion.PageTitle
import z.zndroid.markdown_conversion.main_for_on_link_click.pageIdsInText
import z.zndroid.markdown_conversion.CmEvent
import z.zndroid.markdown_conversion.Decision
import z.zndroid.markdown_conversion.Intent
import z.zndroid.markdown_conversion.MarkerOverlay
import z.zndroid.markdown_conversion.RawInput
import z.zndroid.markdown_conversion.applyChanges
import z.zndroid.markdown_conversion.decide
import z.zndroid.markdown_conversion.main_for_on_link_click.mainOnLinkClick

/**
 * One block, backed by a CodeMirror 6 editor inside the page's ONE shared WebView
 * (`PageEditorHost`).
 *
 * This composable draws nothing. The block's box, its `::` handle and its editor
 * are divs in the host page; the only thing that happens here is wiring: the
 * editor is created in the host, its events are routed into `PageSession`, and an
 * `EditorHandle` is registered so the page input queue can reach it without going
 * through Compose.
 *
 * CodeMirror holds the text. `row.textFieldValue` is the app's copy of it, written
 * only after the editor reports, and `row.lastTextReportedByEditor` is the mark the
 * one-way reconcile rule checks against. Every way text enters or leaves this
 * editor goes through the page input queue:
 *
 * - keys and typed characters are captured in `input_capture.js`, pushed at the
 *   queue here, and applied by the executor in `page_input_executor/`;
 * - outside text (server sync, split, merge) is pushed by whoever wrote it and
 *   applied by the reconcile rule;
 * - caret placement is a queue item too, because a caret that moves before the
 *   block it belongs to exists is the corruption this replaced.
 *
 * This composable never decides anything about a key and never pushes text into
 * the editor.
 *
 * Android-only differences vs web's `MarkdownConversion` component are documented
 * in INVENTED_ON_ANDROID.md (the shared host WebView, the block's box and editor
 * being divs in that page, the WebView also having to take Android focus).
 */
@Composable
fun EditableBlock(
    row: BlockRow,
    session: PageSession,
    host: WebView,
    onOpenPage: (String) -> Unit = {},
    onFocused: () -> Unit = {},
) {
    val isTitle = row.isTitle
    // What kind of row this is, read once at mount. The row's kind never
    // changes after creation (web's MyBlockContent does the same), and making
    // it reactive here would remount the editor on every meta change and drop
    // the user's focus.
    val rowKind = remember(row.blockId) {
        when (kindOf(row)) {
            is RowKind.GroupStart -> "start"
            is RowKind.GroupEnd -> "end"
            else -> "text"
        }
    }
    val scope = rememberCoroutineScope()
    val currentOnOpenPage by rememberUpdatedState(onOpenPage)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // A group_end row is a non-editable edge: it has a box in the host page
    // (the group's bottom edge) but no editor, no handle and no reconcile
    // trigger. Its box is made once here and nothing else touches it.
    if (rowKind == "end") {
        DisposableEffect(row.blockId) {
            Cm.create(
                webView = host,
                id = row.blockId,
                initial = "",
                onEvent = { false },
                rowKind = rowKind,
            )
            onDispose { Cm.destroy(row.blockId) }
        }
        return
    }

    // The token this mount registered its editor handle under. Kept so dispose
    // can remove only its own registration: the same block id can re-mount, and
    // a late dispose of a stale mount must not remove the newer one.
    var handleToken by remember(row.blockId) { mutableStateOf<EditorHandleToken?>(null) }

    // True once this block's editor exists and its handle is registered. The
    // reconcile trigger below waits on it, like web's `ready` signal.
    var editorReady by remember(row.blockId) { mutableStateOf(false) }

    // Change events must be applied one at a time, in the order they arrived.
    //
    // `handleChanges` suspends: its canary reads the editor through the bridge, so
    // it is not the synchronous function web's `on_edit` is. Without this lock a
    // burst of keystrokes starts several handlers that all read the app's copy
    // before any of them has written it, and every one applies its diff to the
    // same stale text. On web that cannot happen: the second change cannot be
    // delivered before the first has been fully handled.
    val changesInOrder = row.changesInOrder

    // Create once per block id, in the shared host page. Events are forwarded
    // through the JS bridge; the callbacks arrive on the JS bridge thread, so
    // anything that touches Compose state hops to Main first.
    DisposableEffect(row.blockId) {
        Cm.create(
            webView = host,
            id = row.blockId,
            initial = row.textFieldValue.text,
            onEvent = { event ->
                when (event) {
                    is CmEvent.Changes -> {
                        E2eEditorRegistry.eventReceived()
                        scope.launch {
                            try {
                                changesInOrder.withLock {
                                    handleChanges(row, session, event)
                                }
                            } finally {
                                // Counted as handled as soon as Main has applied it.
                                E2eEditorRegistry.eventHandled()
                            }
                        }
                        false
                    }
                    is CmEvent.Key -> {
                        // Only reached while window capture is off. With capture
                        // on, `input_capture.js` swallows these keys and the
                        // executor decides and replays them against a snapshot
                        // taken when the item is applied. Kept so an editor
                        // without capture still works.
                        val decision: Decision? = decide(
                            key = event.key,
                            anchor = event.anchor,
                            head = event.head,
                            docLen = event.docLen,
                            ranges = event.ranges,
                            isTitle = isTitle,
                            text = { row.textFieldValue.text },
                        )
                        if (decision?.consume == true) {
                            E2eEditorRegistry.eventReceived()
                            scope.launch {
                                try {
                                    handleKeyIntent(session, row, decision, event.anchor, event.head)
                                } finally {
                                    E2eEditorRegistry.eventHandled()
                                }
                            }
                            true
                        } else {
                            false
                        }
                    }
                    is CmEvent.LinkClick -> {
                        scope.launch {
                            mainOnLinkClick(event.command, event.rest) { target ->
                                currentOnOpenPage(target)
                            }
                        }
                        false
                    }
                    is CmEvent.Selection -> false
                }
            },
            onReady = {
                // Register this block's handle first, so the executor can reach
                // this editor without going through this composable.
                val caller = plexgetPageInputQueueCallerHandle()
                if (caller == null) {
                    android.util.Log.e(
                        "EditableBlock",
                        "err_msg=page input queue is not initialized, so block " +
                            "${row.blockId} has no editor handle, " +
                            "method=onReady, file=MainPages/ViewPage/EditableBlock.kt",
                    )
                } else {
                    val handle = EditorHandle(
                        editorId = row.blockId,
                        blockId = row.blockId,
                        isTitle = isTitle,
                        row = row,
                        webView = host,
                        runIntent = { intent ->
                            // Runs on the executor's coroutine, not on Main, and
                            // `PageSession` mutates Compose state.
                            scope.launch { runStructuralIntent(session, row, intent) }
                        },
                    )
                    handleToken = registerEditorHandle(row.blockId, handle)
                    editorReady = true
                    PageLoadTiming.editorReady(session.pageId, row.blockId)
                }
            },
            onInput = { raw ->
                // `input_capture.js` saw this before CodeMirror did. Capture runs
                // on the JS thread, so this must not touch Compose state; it only
                // pushes at the queue, which is thread-safe.
                val caller = plexgetPageInputQueueCallerHandle()
                if (caller == null) {
                    android.util.Log.e(
                        "EditableBlock",
                        "err_msg=page input queue is not initialized, so a captured " +
                            "input for block ${row.blockId} was dropped, " +
                            "method=onInput, file=MainPages/ViewPage/EditableBlock.kt",
                    )
                } else {
                    when (raw) {
                        is RawInput.TypedText ->
                            caller.pushTypedText(raw.editorId, raw.text)
                        is RawInput.KeyPress -> caller.pushKeyPress(
                            raw.editorId,
                            raw.key,
                            KeyModifiers(raw.shift, raw.ctrl, raw.alt, raw.meta),
                        )
                        is RawInput.PointerDown ->
                            caller.pushUserPointedAtEditor(raw.editorId)
                        is RawInput.EditorReportedText -> caller.pushEditorReportedText(
                            raw.editorId,
                            raw.text,
                            raw.caret,
                        )
                    }
                }
            },
            // The `::` handle is a div in the host page. Tapping it picks the
            // block up into the drag bubble; releasing the drag reports the drop
            // as "put this block before that one" (null = end of the page).
            onMoveBlock = { beforeId ->
                mainHandler.post { session.onMoveBlockTo(row.blockId, beforeId) }
            },
            // The group header's hide/show button.
            onToggleGroup = {
                mainHandler.post { session.toggleGroupHidden(row.blockId) }
            },
            isTitle = isTitle,
            rowKind = rowKind,
            // A block taking DOM focus. Every tap on a block does this, not just
            // the structural actions, so nothing scrolls from here: scrolling on
            // every focus event made each tap jump the page once the keyboard
            // shrank the viewport (2026-12-12). The scroll that split, merge,
            // delete and arrow-nav need lives in the caret placement that ends
            // them (page_input_executor/PlaceCaretInBlockOnceItsEditorIsReady.kt).
            onFocused = {
                mainHandler.post { onFocused() }
            },
        )
        E2eEditorRegistry.register(row.blockId, host)
        onDispose {
            E2eEditorRegistry.unregister(row.blockId)
            handleToken?.let { unregisterEditorHandleIfStillMine(row.blockId, it) }
            // Only this block's box and editor go; the WebView itself outlives
            // every block, and destroying it would kill the whole page.
            Cm.destroy(row.blockId)
        }
    }

    // There is no "push the app's text into CodeMirror" effect any more. That
    // effect was the fast-typing corruption: while a keystroke was in flight the
    // app's copy lagged, and the effect pushed the lagging copy back into the
    // editor, moving the document and the caret backwards.
    //
    // Outside text (remote merge, split, merge) reaches the editor by exactly one
    // path now: whoever writes `row.textFieldValue.text` also pushes a reconcile
    // item at the page input queue, and the executor applies the one-way reconcile
    // rule in `page_input_executor/`. The editor wins when the two disagree.
    //
    // Caret placement is likewise not done here. `PageSession`'s structural
    // methods end by pushing a caret destination at the queue, and the executor
    // places it once the target block's editor is ready.

    // THE single guaranteed reconcile trigger. Android's equivalent of the Effect
    // in web's markdown_conversion.rs: whenever the app's copy of this block's text
    // differs from the last text the editor reported, ask the executor to
    // reconcile. It watches the text itself (a snapshotFlow on the Compose state)
    // instead of relying on each writer to remember a manual push, so split, merge,
    // multi-line paste and remote merge are all covered, including any future
    // writer. This does NOT push text into the editor: it only queues a
    // reconcile item, and the executor applies the one-way rule (the editor wins
    // when it has unreported text). `handleChanges` writes
    // `lastTextReportedByEditor` BEFORE the app's copy, so the app's own echo of an
    // editor change reads as equal here and does nothing. Gated on editorReady so
    // an item is never queued for a handle that is not registered yet; the first
    // emission after ready covers anything written before the editor was reachable.
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        snapshotFlow { row.textFieldValue.text }.collect { appText ->
            if (appText != row.lastTextReportedByEditor.get()) {
                val caller = plexgetPageInputQueueCallerHandle()
                if (caller == null) {
                    android.util.Log.e(
                        "EditableBlock",
                        "err_msg=page input queue is not initialized, so block " +
                            "${row.blockId} was not reconciled, " +
                            "method=reconcileTriggerEffect, " +
                            "file=MainPages/ViewPage/EditableBlock.kt",
                    )
                } else {
                    caller.pushReconcileBlockWithContent(row.blockId, 0)
                }
            }
        }
    }

    // The marker overlay this block should draw: its own badges, and the part of
    // the marker selection that falls inside its text. Derived from the whole
    // block list, which changes on every keystroke, so an identical push is
    // skipped — without that guard every block would get an empty push per
    // character typed anywhere on the page. Same reason web's MarkdownConversion
    // guards its marker_overlay Effect.
    //
    // Rust-equivalent ownership of a marker's position is on this side: the
    // editor only draws. Mapping in the editor as well would leave two opinions
    // about where a marker went, which is how a badge ends up one character off.
    var lastMarkerOverlay by remember(row.blockId) {
        mutableStateOf(MarkerOverlay())
    }
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        snapshotFlow {
            overlayForBlock(session.marker1, session.marker2, session.rows, row.blockId)
        }.collect { overlay ->
            if (overlay != lastMarkerOverlay) {
                lastMarkerOverlay = overlay
                Cm.setMarkers(row.blockId, overlay)
            }
        }
    }

    // Label `[[PageNav|id]]` links with the page's title, visually only. Mirror
    // of web's Effect in markdown_conversion.rs: fires when the editor is ready
    // and whenever the block's text changes (a link was inserted). Only ids this
    // block hasn't looked up yet cause a db read. The editor draws the label;
    // where the title comes from is decided here.
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        val known = HashMap<String, PageTitle>()
        snapshotFlow { row.textFieldValue.text }.collect { text ->
            val missing = pageIdsInText(text).filter { !known.containsKey(it) }
            if (missing.isEmpty()) return@collect
            val found = getTitlesForPageIds(missing)
            found.onSuccess { titles ->
                if (titles.isEmpty()) return@onSuccess
                for ((pageId, title) in titles) {
                    known[pageId] = PageTitle(title, disabled = false)
                }
                Cm.setTitles(row.blockId, known)
            }.onFailure { e ->
                android.util.Log.e(
                    "EditableBlock",
                    "err_msg=title lookup for ${missing} failed: ${e.message}, " +
                        "method=wikilinkTitleEffect, " +
                        "file=MainPages/ViewPage/EditableBlock.kt",
                )
            }
        }
    }

    // The ONE place this editor's editability is decided. While an incoming letter
    // is being merged into the open page (the editing lock), the user must not be
    // able to type. Android has no ghost blocks, so the lock is the whole
    // condition. Keep it a single effect with a single setEditable call: two
    // effects that each wrote it would race and the last to run would win
    // regardless of the other (web keeps its ghost and lock in one Effect for the
    // same reason). Gated on editorReady, like web's `ready`; the flow replays its
    // current value, so a block that mounts while locked starts non-editable.
    //
    // A child of a collapsed group is hidden with CSS but its editor still
    // exists; making it non-editable too keeps a stray tap from putting a
    // caret inside a hidden block.
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        combine(
            plexgetEditingLockedFlow(),
            snapshotFlow { hiddenInCollapsedGroup(session.rows, row.blockId) },
        ) { locked, hidden -> locked || hidden }
            .collect { blocked ->
                Cm.setEditable(row.blockId, !blocked)
            }
    }

}

/** Quotes a string for a log line. */
private fun q(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/**
 * Apply one `changes` event to the app's copy. Runs on Main.
 *
 * Unlike web's `on_edit`, this has no canary that compares the result with the
 * editor's text. Web can compare because its editor calls are synchronous: when
 * `on_edit` runs, the editor holds exactly the text the event describes. Here
 * the events cross from the WebView's thread, so by the time this runs the
 * editor is usually AHEAD of the event, and a comparison would fire on nearly
 * every keystroke of a burst and overwrite the app's copy with text that later
 * events are about to describe again. What keeps the copy right instead is
 * order: events arrive in order, each is diffed against the document the
 * previous one produced, and the per-block lock keeps the reconcile rule from
 * reading the copy and the mark in the middle of an update. If a diff cannot be
 * applied at all the copy has genuinely diverged, and then the editor wins.
 *
 * The mark is written BEFORE the app's copy, which is what makes the copy change
 * read as an echo to the reconcile rule instead of as "someone outside changed
 * this block".
 */
private suspend fun handleChanges(
    row: BlockRow,
    session: PageSession,
    event: CmEvent.Changes,
) {
    val idx = session.rows.indexOfFirst { it === row }
    if (idx < 0) {
        android.util.Log.i("E2EChanges", "block=${row.blockId} applied=no reason=row_gone")
        E2eEditorRegistry.noteStaleDrop()
        return
    }
    val current = row.textFieldValue.text
    val applied = runCatching { applyChanges(current, event.changes) }.getOrNull()
    val newText: String = applied ?: run {
        // The diff does not fit the app's copy: the copy really has diverged.
        // The editor is the truth for what was typed.
        val editorText = Cm.getText(row.blockId)
        android.util.Log.e(
            "EditableBlock",
            "err_msg=changes did not apply to the app's copy ${q(current)} of block " +
                "${row.blockId}; resyncing from the editor (${editorText?.let { q(it) }}), " +
                "method=handleChanges, file=MainPages/ViewPage/EditableBlock.kt",
        )
        E2eEditorRegistry.noteStaleDrop()
        if (editorText == null) return
        editorText
    }
    if (newText == current) {
        android.util.Log.i("E2EChanges", "block=${row.blockId} applied=no reason=noop")
        return
    }
    val caret = event.head.coerceIn(0, newText.length)
    android.util.Log.i(
        "E2EChanges",
        "block=${row.blockId} applied=yes current=${q(current)} -> ${q(newText)}"
    )
    row.lastTextReportedByEditor.set(newText)
    session.onInput(idx, TextFieldValue(newText, selection = TextRange(caret)))
}

/**
 * Runs a structural Intent through the session's own methods. Called from the
 * editor handle's `runIntent`, so the executor decides what to run and this only
 * carries it out.
 *
 * Every one of these ends by pushing a caret destination at the page input queue.
 * The executor is waiting for that destination before it applies the next item, so
 * a path that forgets it stalls the queue until the timeout.
 */
private fun runStructuralIntent(session: PageSession, row: BlockRow, intent: Intent) {
    val idx = session.rows.indexOfFirst { it === row }
    if (idx < 0) {
        android.util.Log.e(
            "EditableBlock",
            "err_msg=block ${row.blockId} is not in the session any more, so $intent was not " +
                "run, method=runStructuralIntent, " +
                "file=MainPages/ViewPage/EditableBlock.kt",
        )
        // Still answer the in-flight item, or the executor stalls for the timeout.
        focusStay()
        return
    }
    when (intent) {
        is Intent.NavUp -> session.onArrow(idx, goDown = false)
        is Intent.NavDown -> session.onArrow(idx, goDown = true)
        is Intent.Split -> session.onEnter(idx, intent.before.length)
        is Intent.MergeUp -> session.onBackspaceAtStart(idx)
        is Intent.EnterWithoutSplit -> Unit
    }
}

/** Runs on Main. `anchor`/`head` come from the CM key event. */
private fun handleKeyIntent(
    session: PageSession,
    row: BlockRow,
    decision: Decision,
    anchor: Int,
    head: Int,
) {
    val idx = session.rows.indexOfFirst { it === row }
    if (idx < 0) return
    when (decision.intent) {
        is Intent.NavUp -> session.onArrow(idx, goDown = false)
        is Intent.NavDown -> session.onArrow(idx, goDown = true)
        is Intent.Split -> session.onEnter(idx, minOf(anchor, head))
        is Intent.MergeUp -> session.onBackspaceAtStart(idx)
        is Intent.EnterWithoutSplit -> Unit
    }
}

