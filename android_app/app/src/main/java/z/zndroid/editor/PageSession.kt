package z.zndroid.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Job
import rustlib.my_yrs_lib.BossOfYrs
import z.zndroid.complex_state.page_input_queue.CaretDestination
import z.zndroid.db.reads.BlockMirrorRow

class BlockRow(
    val blockId: String,
    val isTitle: Boolean,
    initialText: String,
    initialMeta: String = ""
) {
    /**
     * The row's `meta` JSON column (every_block_in_existence.meta). A group
     * marker's role lives here; `""` is a plain text block. Compose state so a
     * hide toggle or a remote meta change re-renders the group.
     */
    var meta by mutableStateOf(initialMeta)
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

/**
 * One open page's editing session. The methods are implemented as extensions
 * on PageSession, one file per concern, all in this package:
 *  - page_session_editing_rules.kt: applyInput, applyEnter, applyMultiLineInput,
 *    applyBackspaceAtStart, applyDeleteBlock, applyDeleteBlockById,
 *    applyMoveUp, applyMoveDown, applyMoveBlockTo, applyArrow
 *  - page_session_marker_and_group_actions.kt: applySetMarker,
 *    applyClearMarkers, applyRemoveEmptiedGroups, applyToggleGroupHidden,
 *    applyGroupFromMarkers, applyDeleteGroupAtCaret
 *  - page_session_remote_rows.kt: applyRemoteRowsFromMirror
 *  - page_session_lifecycle.kt: applyIsIdle, applyRequestRebuildFromDb,
 *    applyFlush, applyFlushAsync, applyQueueEmptyBody,
 *    applyMarkTheDocAsAheadOfTheDb, applyDestroyWithoutFlushAsync,
 *    applyDestroyWithoutFlush, applyDestroyAfterFlushAsync,
 *    applyDestroyAfterFlush
 *
 * The members below keep the original names and signatures and just call the
 * extension, so callers outside this package need no import of the extension.
 */
class PageSession(
    internal val boss: BossOfYrs,
    internal val pageId: String,
    internal val isMainMenu: Boolean,
    mirrorRows: List<BlockMirrorRow>,
    internal val onFailure: () -> Unit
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
        internal set

    internal val batcher = PageBatcher(boss, pageId, isMainMenu, onFailure)

    init {
        for (row in mirrorRows) {
            rows.add(BlockRow(row.blockId, row.isTitle, row.content, row.meta))
        }
    }

    // Editing rules, see page_session_editing_rules.kt.
    fun onInput(rowIndex: Int, newValue: TextFieldValue) = applyInput(rowIndex, newValue)
    fun onEnter(rowIndex: Int, cursorPos: Int) = applyEnter(rowIndex, cursorPos)
    fun onMultiLineInput(rowIndex: Int, newValue: TextFieldValue) =
        applyMultiLineInput(rowIndex, newValue)
    fun onBackspaceAtStart(rowIndex: Int) = applyBackspaceAtStart(rowIndex)
    fun onDeleteBlock(rowIndex: Int) = applyDeleteBlock(rowIndex)
    fun deleteBlockById(blockId: String): Boolean = applyDeleteBlockById(blockId)
    fun onMoveUp(rowIndex: Int) = applyMoveUp(rowIndex)
    fun onMoveDown(rowIndex: Int) = applyMoveDown(rowIndex)
    fun onMoveBlockTo(blockId: String, beforeId: String?): Boolean =
        applyMoveBlockTo(blockId, beforeId)
    fun onArrow(rowIndex: Int, goDown: Boolean): Boolean = applyArrow(rowIndex, goDown)

    // Marker and group actions, see page_session_marker_and_group_actions.kt.
    fun setMarker(which: Int, marker: TextMarker) = applySetMarker(which, marker)
    fun clearMarkers() = applyClearMarkers()
    fun removeEmptiedGroups() = applyRemoveEmptiedGroups()
    fun toggleGroupHidden(startBlockId: String) = applyToggleGroupHidden(startBlockId)
    fun groupFromMarkers() = applyGroupFromMarkers()
    fun deleteGroupAtCaret(blockId: String) = applyDeleteGroupAtCaret(blockId)

    // Remote rows, see page_session_remote_rows.kt.
    suspend fun applyRemoteRows(fetchMirror: suspend () -> List<BlockMirrorRow>) =
        applyRemoteRowsFromMirror(fetchMirror)

    // Lifecycle, see page_session_lifecycle.kt.
    fun isIdle(): Boolean = applyIsIdle()
    fun requestRebuildFromDb() = applyRequestRebuildFromDb()
    suspend fun flush(): Result<Unit> = applyFlush()
    fun flushAsync() = applyFlushAsync()
    fun queueEmptyBody() = applyQueueEmptyBody()
    fun markTheDocAsAheadOfTheDb() = applyMarkTheDocAsAheadOfTheDb()
    fun destroyWithoutFlushAsync(): Job = applyDestroyWithoutFlushAsync()
    suspend fun destroyWithoutFlush() = applyDestroyWithoutFlush()
    fun destroyAfterFlushAsync(): Job = applyDestroyAfterFlushAsync()
    suspend fun destroyAfterFlush() = applyDestroyAfterFlush()

    /**
     * True when this page's in-memory yrs doc is known to be ahead of
     * `pages.blobbed_page`: a merge from the server landed in [boss] and the db
     * write that should have stored it then failed, so the transaction rolled
     * back and the doc did not. Queued edits were computed against the text that
     * merge produced, so the reload path destroys this session without flushing.
     *
     * Set by the sync recovery in `sync/owner_of_interacting_with_server/ApplyLetter.kt`
     * just before it asks ViewPage to rebuild, and for every page still open
     * when ResetWorld wiped the local data (that doc belongs to the old world;
     * see OpenPageRegistry.markAllOpenPagesForDiscard). It stays false
     * everywhere else, so a normal reload still flushes.
     */
    @Volatile
    var docIsAheadOfTheDb: Boolean = false
        internal set
}