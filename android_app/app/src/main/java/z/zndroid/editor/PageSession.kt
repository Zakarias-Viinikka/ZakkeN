package z.zndroid.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import rustlib.my_yrs_lib.BossOfYrs
import rustlib.my_yrs_lib.PositionToInsert
import rustlib.text_diff.getDiff
import z.zndroid.complex_state.page_input_queue.CaretDestination
import z.zndroid.complex_state.page_input_queue.focusAtEnd
import z.zndroid.complex_state.page_input_queue.focusAtPos
import z.zndroid.complex_state.page_input_queue.focusAtStart
import z.zndroid.complex_state.page_input_queue.focusStay
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.db.reads.BlockMirrorRow
import java.util.UUID

class BlockRow(
    val blockId: String,
    val isTitle: Boolean,
    initialText: String
) {
    /**
     * The app's copy of this block's text. NOT the owner of it: CodeMirror holds
     * the text, and this is written only after the editor reports. See
     * `complex_state/page_input_queue/` and `page_input_executor/`.
     */
    var textFieldValue by mutableStateOf(TextFieldValue(initialText))

    /**
     * The last text the editor reported, through a `changes` event or an
     * `editor_reported_text` item. This is the reconcile rule's "did we push
     * this?" mark: text is pushed into the editor only when
     * [textFieldValue]'s text differs from this AND the editor's own current
     * text still equals this.
     *
     * It replaces the two marks this row used to carry (`syncedWithCm` and
     * `lastKnownText`), which were both trying to answer the same question from
     * different threads. Written on Main by `handleChanges`, before the app's
     * copy is written, so a change that came from the editor reads as an echo
     * rather than as "someone outside changed it".
     *
     * An AtomicReference because the WebView's JS thread reads it while a
     * `changes` event is being dispatched.
     */
    val lastTextReportedByEditor = java.util.concurrent.atomic.AtomicReference(initialText)

    /**
     * Held by `handleChanges` for the whole of one `changes` event (the mark and
     * the app's copy are written inside it), and by the reconcile rule for its
     * whole check-and-push. Without it the executor thread can read the app's
     * copy and the mark between the two writes, decide "someone outside changed
     * this block", and push the stale copy into the editor, deleting what was
     * just typed. Web has no such lock because its events are handled before
     * the next item starts.
     */
    val changesInOrder = kotlinx.coroutines.sync.Mutex()

    val focusRequester = FocusRequester()
}

class PageSession(
    val boss: BossOfYrs,
    val pageId: String,
    val isMainMenu: Boolean,
    mirrorRows: List<BlockMirrorRow>,
    private val onFailure: () -> Unit
) {
    val rows = mutableStateListOf<BlockRow>()

    /**
     * The two text markers, session only: not in yrs, not sent to the server,
     * gone when the page closes. Mirror of web's `MarkerState` signals, which
     * live in `DragReorderContainer`.
     *
     * A marker is a position, not a selection; the selection is whatever lies
     * between the two in row order. See `marker_state.kt`.
     */
    var marker1 by mutableStateOf<TextMarker?>(null)
    var marker2 by mutableStateOf<TextMarker?>(null)

    /** Put [marker] in slot 1 or 2. Web's `place_marker` callbacks do the same write. */
    fun setMarker(which: Int, marker: TextMarker) {
        if (which == 1) marker1 = marker else marker2 = marker
    }

    /** Drop both markers. Web's `clear_markers` callback. */
    fun clearMarkers() {
        marker1 = null
        marker2 = null
    }

    /**
     * Where the last structural action asked for the caret to go, as the caret
     * destination it pushed at the page input queue. Null when the queue is not
     * initialized.
     *
     * The queue is what actually places the caret, and only an open page has
     * editors to place one in. This field exists for the callers that cannot see
     * a caret at all: the dev checks in `Tests/OpsChecks.kt` drive a session with
     * no UI and still need to assert that a split or a paste asked for the caret
     * where it should have. It is not read by the app.
     */
    var lastCaretRequest: CaretDestination.PlaceCaretAt? = null
        private set
    private val batcher = PageBatcher(boss, pageId, isMainMenu, onFailure)

    init {
        for (row in mirrorRows) {
            rows.add(BlockRow(row.blockId, row.isTitle, row.content))
        }
    }

    fun onInput(rowIndex: Int, newValue: TextFieldValue) {
        val row = rows[rowIndex]
        val old = row.textFieldValue
        if (newValue.text == old.text) {
            row.textFieldValue = newValue
            return
        }
        // A marker is glued to its spot in the text, so it has to move before
        // anyone downstream reads the new text and the old marker. Web does the
        // same thing in its container's on_input wrapper, before the app sees
        // the event.
        val shifted = shiftMarkersForBlock(marker1, marker2, row.blockId, old.text, newValue.text)
        if (shifted.first != marker1) marker1 = shifted.first
        if (shifted.second != marker2) marker2 = shifted.second
        val diff = getDiff(old.text, newValue.text)
        batcher.pushEdit(row.blockId, diff)
        row.textFieldValue = newValue
    }

    fun onEnter(rowIndex: Int, cursorPos: Int) {
        val row = rows[rowIndex]
        val text = row.textFieldValue.text
        val cursor = cursorPos.coerceIn(0, text.length)
        android.util.Log.i(
            "E2EChanges",
            "onEnter block=${row.blockId} shadow=\"$text\" cmCursor=$cursorPos " +
                "usedCursor=$cursor"
        )
        val head = text.substring(0, cursor)
        val tail = text.substring(cursor)

        if (head != text) {
            batcher.pushEdit(row.blockId, getDiff(text, head))
        }

        val newId = UUID.randomUUID().toString().replace("-", "")
        val above = row.blockId
        val below = rows.getOrNull(rowIndex + 1)?.blockId
        batcher.pushAdd(newId, tail, PositionToInsert.Between(above, below))

        val newRow = BlockRow(newId, false, tail)
        rows.add(rowIndex + 1, newRow)
        row.textFieldValue = row.textFieldValue.copy(
            text = head,
            selection = TextRange(head.length)
        )
        lastCaretRequest = focusAtStart(newId)
    }

    /**
     * Handles input containing one or more newlines (soft-keyboard Enter or
     * multi-line paste). Splits normalized lines into the current block plus
     * newly inserted blocks below it, preserving text before/after the paste
     * and placing focus at the exact cursor location in the target block.
     */
    fun onMultiLineInput(rowIndex: Int, newValue: TextFieldValue) {
        val row = rows[rowIndex]
        val oldText = row.textFieldValue.text
        val rawText = newValue.text
        val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val parts = normalized.split('\n')
        if (parts.size <= 1) {
            onInput(rowIndex, newValue.copy(text = normalized))
            return
        }

        val rawCursor = newValue.selection.start.coerceIn(0, rawText.length)
        val normalizedCursor = rawText.substring(0, rawCursor)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .length

        var remaining = normalizedCursor
        var targetPartIdx = parts.lastIndex
        var targetOffset = parts.last().length
        for (i in parts.indices) {
            val lineLen = parts[i].length
            if (remaining <= lineLen) {
                targetPartIdx = i
                targetOffset = remaining
                break
            }
            remaining -= lineLen + 1
        }

        val firstText = parts[0]
        if (firstText != oldText) {
            batcher.pushEdit(row.blockId, getDiff(oldText, firstText))
        }
        row.textFieldValue = row.textFieldValue.copy(
            text = firstText,
            selection = TextRange(firstText.length)
        )

        val originalBelow = rows.getOrNull(rowIndex + 1)?.blockId
        var prevId = row.blockId
        val insertedRows = ArrayList<BlockRow>(parts.size - 1)
        for (i in 1 until parts.size) {
            val newId = UUID.randomUUID().toString().replace("-", "")
            val partText = parts[i]
            batcher.pushAdd(newId, partText, PositionToInsert.Between(prevId, originalBelow))
            val newRow = BlockRow(newId, false, partText)
            rows.add(rowIndex + i, newRow)
            insertedRows.add(newRow)
            prevId = newId
        }

        val targetRow = if (targetPartIdx == 0) row else insertedRows[targetPartIdx - 1]
        if (targetPartIdx == 0) {
            targetRow.textFieldValue = targetRow.textFieldValue.copy(
                selection = TextRange(targetOffset)
            )
        }
        lastCaretRequest = focusAtPos(targetRow.blockId, targetOffset)
    }

    fun onBackspaceAtStart(rowIndex: Int) {
        // Every return path must answer the in-flight item with exactly one caret
        // destination, or the executor waits out STRUCTURAL_DESTINATION_TIMEOUT_MS
        // (a one-second input freeze). Mirrors web's on_merge_with_above.rs.
        //
        // Decided: like web's on_delete_request, an empty body block directly under
        // the title is deleted and the caret goes to the end of the title. The
        // normal-block guard (a page always keeps one body block) lives here too,
        // because the menu's onDeleteBlock is not on this path.
        val row = rows[rowIndex]
        if (row.isTitle) {
            focusStay()
            return
        }
        val aboveIndex = rowIndex - 1
        if (aboveIndex < 0) {
            focusStay()
            return
        }
        val above = rows[aboveIndex]
        if (above.isTitle) {
            // A non-empty block never merges into the title. An empty one is
            // deleted unless it is the only body block.
            if (row.textFieldValue.text.isEmpty() && rows.count { !it.isTitle } > 1) {
                batcher.pushDelete(row.blockId)
                rows.removeAt(rowIndex)
                focusAtEnd(above.blockId)
            } else {
                focusStay()
            }
            return
        }

        if (row.textFieldValue.text.isEmpty()) {
            val targetOffset = above.textFieldValue.text.length
            above.textFieldValue = above.textFieldValue.copy(
                selection = TextRange(targetOffset)
            )
            batcher.pushDelete(row.blockId)
            rows.removeAt(rowIndex)
            focusAtEnd(above.blockId)
        } else if (above.textFieldValue.text.isEmpty()) {
            batcher.pushDelete(above.blockId)
            rows.removeAt(aboveIndex)
            focusAtStart(row.blockId)
        } else {
            val aboveOld = above.textFieldValue.text
            val joinOffset = aboveOld.length
            val combined = aboveOld + row.textFieldValue.text
            // Push the appending edit BEFORE mutating the row's shadow text.
            // If we compute the diff after the mutation the diff is NoDiff
            // and the merged text never reaches the boss. Later edits then
            // overrun the shorter boss text and yrs throws "couldn't remove
            // N items from an array". This is the 2026-11-25 device bug
            // called "save failed couldn't remove 3 items from an array".
            batcher.pushEdit(above.blockId, getDiff(aboveOld, combined))
            above.textFieldValue = above.textFieldValue.copy(
                text = combined,
                selection = TextRange(joinOffset)
            )
            batcher.pushDelete(row.blockId)
            rows.removeAt(rowIndex)
            focusAtPos(above.blockId, joinOffset)
        }
    }

    fun onDeleteBlock(rowIndex: Int) {
        if (rowIndex <= 0) return
        val row = rows[rowIndex]
        if (row.isTitle) return
        val normalCount = rows.count { !it.isTitle }
        if (normalCount <= 1) return
        val focusIdx = (rowIndex - 1).coerceAtLeast(0)
        val focusRow = rows.getOrNull(focusIdx)
        deleteBlockById(row.blockId)
        if (focusRow != null) {
            focusAtEnd(focusRow.blockId)
        }
    }

    /**
     * The page edit half of deleting a block: queue the delete and drop the row.
     * Nothing about the caret, no guard.
     *
     * Mirror of web's `db::ui_ops::delete_block`, which is also just the page
     * edit; web's callers decide the rest. `onDeleteBlock` is the user action
     * and keeps its guard and caret request on top of this.
     *
     * Returns false when no row has that id, so a caller working from stale ids
     * can tell.
     */
    fun deleteBlockById(blockId: String): Boolean {
        val index = rows.indexOfFirst { it.blockId == blockId }
        if (index < 0) {
            android.util.Log.e(
                "PageSession",
                "err_msg=no row has block $blockId, so nothing was deleted, " +
                    "method=deleteBlockById, file=editor/PageSession.kt",
            )
            return false
        }
        batcher.pushDelete(blockId)
        rows.removeAt(index)
        return true
    }

    fun onMoveUp(rowIndex: Int) {
        if (rowIndex < 2) return
        val moved = rows[rowIndex]
        if (moved.isTitle) return
        val above1 = rows[rowIndex - 1]
        val above2 = rows[rowIndex - 2]
        batcher.pushMove(moved.blockId, above2.blockId, above1.blockId)
        rows.removeAt(rowIndex)
        rows.add(rowIndex - 1, moved)
    }

    fun onMoveDown(rowIndex: Int) {
        if (rowIndex >= rows.size - 1) return
        val moved = rows[rowIndex]
        if (moved.isTitle) return
        val below1 = rows[rowIndex + 1]
        val below2 = rows.getOrNull(rowIndex + 2)
        batcher.pushMove(moved.blockId, below1.blockId, below2?.blockId)
        rows.removeAt(rowIndex)
        rows.add(rowIndex + 1, moved)
    }

    /**
     * Move [blockId] so it lands directly before [beforeId] — or at the end of
     * the page when [beforeId] is null. This is the drag bubble's drop: Android
     * reorders blocks within the page and nowhere else, and the bubble drag is
     * the only way a block moves at all.
     *
     * The title is never a candidate: index 0 stays, and nothing lands there.
     * A drop that would leave the order unchanged does nothing — no queued move,
     * no row mutation. The move is pushed with the neighbours of the FINAL
     * order, which is what the years move op expects.
     *
     * Returns false when the drop was refused (stale ids, or the title), after
     * logging it; the caller has nothing to undo on that path.
     */
    fun onMoveBlockTo(blockId: String, beforeId: String?): Boolean {
        val from = rows.indexOfFirst { it.blockId == blockId }
        if (from < 0) {
            android.util.Log.e(
                "PageSession",
                "err_msg=no row has block $blockId, so nothing was moved, " +
                    "method=onMoveBlockTo, file=editor/PageSession.kt",
            )
            return false
        }
        val moved = rows[from]
        if (moved.isTitle) {
            android.util.Log.e(
                "PageSession",
                "err_msg=block $blockId is the title, so nothing was moved, " +
                    "method=onMoveBlockTo, file=editor/PageSession.kt",
            )
            return false
        }
        if (beforeId == blockId) return true
        if (beforeId != null && rows.none { it.blockId == beforeId }) {
            android.util.Log.e(
                "PageSession",
                "err_msg=no row has block $beforeId, which is what block " +
                    "$blockId was dropped before, so nothing was moved, " +
                    "method=onMoveBlockTo, file=editor/PageSession.kt",
            )
            return false
        }
        // Take the moving row out first, then read `beforeId`'s slot in what is
        // left: that is the index it has to be inserted at. Never index 0.
        val without = rows.filterIndexed { i, _ -> i != from }
        val insertAt = if (beforeId == null) {
            without.size
        } else {
            without.indexOfFirst { it.blockId == beforeId }.coerceAtLeast(1)
        }
        if (insertAt == from) return true
        val above = without[insertAt - 1]
        val below = without.getOrNull(insertAt)
        batcher.pushMove(moved.blockId, above.blockId, below?.blockId)
        rows.removeAt(from)
        rows.add(insertAt, moved)
        return true
    }

    fun onArrow(rowIndex: Int, goDown: Boolean): Boolean {
        if (goDown) {
            val next = rows.getOrNull(rowIndex + 1) ?: run {
                // Same rule as onBackspaceAtStart: always answer the in-flight item.
                focusStay()
                return false
            }
            focusAtStart(next.blockId)
            return true
        } else {
            if (rowIndex <= 0) {
                focusStay()
                return false
            }
            val prev = rows[rowIndex - 1]
            focusAtEnd(prev.blockId)
            return true
        }
    }

    fun queueEmptyBody() {
        val last = rows.lastOrNull() ?: return
        if (last.isTitle.not()) return
        val newId = UUID.randomUUID().toString().replace("-", "")
        batcher.pushAdd(newId, "", PositionToInsert.Between(last.blockId, null))
        rows.add(BlockRow(newId, false, ""))
    }

    /**
     * A remote letter was merged into this page's boss and the db mirror.
     * Bring the visible rows in line with the mirror, keeping the row
     * objects (so focus and cursor survive) for blocks that still exist.
     *
     * If local edits are still queued, flush first, then re-read the
     * mirror via [fetchMirror]. The mirror the caller captured may be
     * stale by the time the flush finishes; fetching after the flush
     * guarantees the rows we apply match the DB. On flush failure
     * [batcher] has already called onFailure (which reloads the page);
     * we do not apply rows on that path. Safe to call from any thread;
     * the row mutation runs on Main.
     */
    suspend fun applyRemoteRows(fetchMirror: suspend () -> List<BlockMirrorRow>) {
        if (batcher.hasPending()) {
            val result = batcher.flush()
            if (result.isFailure) return
        }
        val mirror = fetchMirror()
        withContext(Dispatchers.Main) { applyRemoteRowsNow(mirror) }
    }

    private fun applyRemoteRowsNow(mirrorRows: List<BlockMirrorRow>) {
        val byId = rows.associateBy { it.blockId }
        val caller = plexgetPageInputQueueCallerHandle()
        val next = mirrorRows.map { m ->
            val row = byId[m.blockId] ?: return@map BlockRow(m.blockId, m.isTitle, m.content)
            val current = row.textFieldValue
            if (current.text != m.content) {
                val end = m.content.length
                row.textFieldValue = current.copy(
                    text = m.content,
                    selection = TextRange(
                        current.selection.start.coerceAtMost(end),
                        current.selection.end.coerceAtMost(end)
                    )
                )
                // The mirror is written first because it is the app's copy of
                // what the db now holds; getting it into the editor goes through
                // the reconcile rule and nothing else. The executor decides,
                // against the editor's text at that moment, whether it is safe to
                // push: if the editor moved ahead on its own, the editor wins.
                if (caller == null) {
                    android.util.Log.e(
                        "PageSession",
                        "err_msg=page input queue is not initialized, so block ${m.blockId} " +
                            "was not reconciled, method=applyRemoteRowsNow, " +
                            "file=editor/PageSession.kt",
                    )
                } else {
                    caller.pushReconcileBlockWithContent(m.blockId, 0)
                }
            }
            row
        }
        val same = next.size == rows.size && next.indices.all { next[it] === rows[it] }
        if (!same) {
            rows.clear()
            rows.addAll(next)
        }
    }


    /** True when nothing is queued and no flush is writing. */
    fun isIdle(): Boolean = !batcher.hasPending()

    /**
     * Asks ViewPage to rebuild this page from the db. This is the same
     * [onFailure] the batcher fires after a failed save (ViewPage's
     * `reloadToken++`), exposed for the sync path: a merge into [boss] that the
     * db write then rejected leaves [boss] ahead of `pages.blobbed_page`, and the
     * only way Android has to get a doc back in line with the db is a fresh
     * session. [onFailure] bumps Compose state, so call this on Main.
     */
    fun requestRebuildFromDb() {
        onFailure()
    }

    suspend fun flush(): Result<Unit> = batcher.flush()

    fun flushAsync() = batcher.flushAsync()

    /**
     * True when this page's in-memory yrs doc is known to be ahead of
     * `pages.blobbed_page`: a merge from the server landed in [boss] and the db
     * write that should have stored it then failed, so the transaction rolled
     * back and the doc did not. Queued edits were computed against the text that
     * merge produced, so the reload path destroys this session without flushing.
     *
     * Set by the sync recovery in `sync/owner_of_interacting_with_server/ApplyLetter.kt`
     * just before it asks ViewPage to rebuild. It stays false everywhere else, so
     * a normal reload still flushes.
     */
    @Volatile
    var docIsAheadOfTheDb: Boolean = false
        private set

    /** See [docIsAheadOfTheDb]. Call before [requestRebuildFromDb]. */
    fun markTheDocAsAheadOfTheDb() {
        docIsAheadOfTheDb = true
        batcher.markTheDocAsAheadOfTheDb()
    }

    /**
     * Destroy [boss] and [batcher] without writing anything still queued.
     * See [docIsAheadOfTheDb]. Safe to call from Compose `onDispose`.
     */
    fun destroyWithoutFlushAsync(): Job = batcher.destroyWithoutFlushAsync {
        runCatching { boss.destroy() }
    }

    /** Non-async [destroyWithoutFlushAsync]; awaits the batcher's teardown. */
    suspend fun destroyWithoutFlush() {
        destroyWithoutFlushAsync().join()
    }

    /**
     * Asynchronously flush pending edits, destroy [boss], and destroy [batcher].
     * Safe to call from Compose `onDispose` without blocking the UI thread.
     */
    fun destroyAfterFlushAsync(): Job = batcher.flushAndDestroyAsync {
        runCatching { boss.destroy() }
    }

    /**
     * Flush, destroy the yrs boss, and stop accepting further edits.
     * Call once this session has been replaced; the caller must await
     * completion before reading from the DB or calling anything else on [boss].
     */
    suspend fun destroyAfterFlush() {
        destroyAfterFlushAsync().join()
    }
}

