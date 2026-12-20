# editor - file guide
Checked 2026-12-20.

Page-scoped editing machinery. No UI here; ViewPage and EditableBlock call into it.

- PageSession.kt: BlockRow plus PageSession. Holds the fields (rows, marker1/2, batcher, lastCaretRequest, docIsAheadOfTheDb), the init, and thin members with the original names that call the apply* extensions in the next four files, so callers outside this package keep their call sites.
- page_session_editing_rules.kt: applyInput, applyEnter, applyMultiLineInput, applyBackspaceAtStart, applyDeleteBlock, applyDeleteBlockById, applyMoveUp, applyMoveDown, applyMoveBlockTo, applyArrow.
- page_session_marker_and_group_actions.kt: applySetMarker, applyClearMarkers, applyRemoveEmptiedGroups, applyToggleGroupHidden, applyGroupFromMarkers, applyDeleteGroupAtCaret.
- page_session_remote_rows.kt: applyRemoteRowsFromMirror (flush if pending, then apply the mirror rows on Main).
- page_session_lifecycle.kt: applyIsIdle, applyRequestRebuildFromDb, applyFlush, applyFlushAsync, applyQueueEmptyBody, applyMarkTheDocAsAheadOfTheDb, applyDestroyWithoutFlushAsync, applyDestroyWithoutFlush, applyDestroyAfterFlushAsync, applyDestroyAfterFlush.
- PageBatcher.kt: ordered write queue with 500 ms debounce. One transaction per flush, edit squashing, failure triggers popup and reload. Mirrors the Rust batcher.
- group_structure.kt: pure port of web group_structure.rs (meta parsing, group spans, caret eligibility, visuals).
- marker_state.kt: text marker and selection model for copy/cut/delete spans (TextMarker, badges, highlight, shifting on edit).
- OpenPageRegistry.kt: which pages have a live ViewPage. Used by sync to merge into the open doc, and by close/flush coordination.

Entry points: PageSession.kt, PageBatcher.kt.
