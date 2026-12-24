ZakkeN Project - Library Guide for AI
Folders under `app/src/` that hold many Kotlin files have a `file_guide.md` that says in a few lines what each file is for and which are the entry points. Read it before opening files in a folder. (2026-12-20)

## Source layout (2026-12-20)

Most big files were split into several files in the same package, so package names did not change. Object `Cm` and `PageSession` keep their public APIs; the `apply*` bodies of `PageSession` and the bridge internals of `Cm` moved to extensions and helpers. The debug e2e commands live in `z.zndroid.e2e_actions`; `E2eReceiver` is a thin dispatcher. The marker-hunt probe code (E2EMARK / E2EMarkers / setMarkersOldProbe) was removed on 2026-12-20.

This project uses Rust libraries exposed to Android via UniFFI. The main ones:

z_db: SQLite database wrapper (db_wrapper)
protocol: data types (records, enums) and serialization
client_table_blueprints: table schemas and row creation helpers
yrs: Yrs CRDT wrappers for page content and sync
love_letter: edit contract types and serialization for client-server communication
text_diff: character-level diffing and "squashing" logic for text editing
vec_embed_android: on-device text embeddings (fastembed + ONNX Runtime, live in android_app/vec_embed_android), see docs/vec_embed_android.md

Kotlin generated bindings:
com.z_db.android_mascot (from db_wrapper)
uniffi.protocol (from protocol)
rustlib.client_table_blueprints (from client_table_blueprints)
rustlib.my_yrs_lib (from yrs)
rustlib.love_letter (from love_letter)
rustlib.text_diff (from text_diff)
rustlib.vec_embed_android (from android_app/vec_embed_android)

Core database object: LiveForever
Methods: create_table, create_foreign_table, list_tables, get_data, get_data_ordered, insert_data, drop_table, edit_col_in_row, edit_col_in_row_where, check_table, delete_row, delete_row_where, begin_all_or_nothing, everything_went_perfectly, regret_everything, swap_columns, create_index, check_index, add_column, remove_column, export_database, export_tables, create_table_from_export, copy_table.

Use `awaitReady()` before calling DB methods in UI components.

Database Lifecycle & Schema Migrations:
All table schemas are managed via `z.zndroid.db.migrations.MigrationManager`. It executes a transactional walk-loop on initialization inside `DbManager.init(context)`. Version states are tracked inside the `SchemaVersion` enum (LATEST is V8; frozen snapshot files exist for Version0-8, and V3 onward use a `FrozenTable` list). The version number is persisted under the `schema_version` key in `key_value_storage`. (2026-12-01) The schema was bumped to V6: `pages.page_status` was a BLOB holding a serialized `YrsActivePages` yrs document (which pages were active), and `pages.page_is_disabled` is TEXT holding `"true"` / `"false"` (whether a page is disabled). `V5.updateOnce` converts the rows the way web's `version3.rs` did it the other way round, then renames the column in place. (2026-12-14) The schema was bumped to V7 for the groups feature: `every_block_in_existence` gained a `meta` column at the end (TEXT, NOT NULL, default `''`), one JSON string per row. `V6.updateOnce` adds it with `db.addColumn` and `defaultValue = "''"` (z_db refuses a NOT NULL added column with no default; the quoted form is the SQL empty string). (2026-12-24) The schema was bumped to V8: `pages` gained `vec_embed` (BLOB, NOT NULL) at index 6, the page's embedding bytes (derived data, see docs/vec_embed_android.md). `V7.updateOnce` adds it with `db.addColumn` and `defaultValue = "X''"` (the SQL empty-blob literal; an empty vec_embed means not embedded yet). `newPageRow` writes an empty blob. A host-side schema drift detector lives at `schema_drift_detector/` and compares the Rust blueprints against the LATEST frozen snapshot and `TableDescriptors.kt`; it runs as a `preBuild` Gradle task and in `build_and_install.sh`.

Table blueprints (client_table_blueprints - Note: Historic snapshots are frozen inside `z.zndroid.db.migrations.schemas` package):
pages: id, page_id, blobbed_page, page_is_disabled, version, is_main_menu_page, vec_embed
backlinks: id, page_that_holds_link_id, page_being_linked_to_id, disabled, version
every_block_in_existence: id, is_title, is_part_of_main_menu_page, content, my_id_as_given_by_yrs, id_of_page_i_belong_to, frac_position, page_is_disabled, meta
client_love_letter: id, snapshot_of_edit, love_letter_sketch, session_id, target_id
key_value_storage: id, key, value
incoming_love_letters: id, love_letter, target_page_id
logs: id, timestamp, level, category, source, session_id, message (no details / details_type columns)
seen_server_letters: id, letter_id (added in V4; Android doesn't read or write it yet — reserved for the sync receive loop)

Column descriptors (Android's substitute for Rust's generic SchemaColumn<T>):
`z.zndroid.db.schema` holds one object per table (PagesTableSchema, EveryBlockInExistenceTableSchema, etc.). Each column is a `ColumnDescriptor<T>` with name, typeName, and unwrap(Col) -> T. The host-side `schema_drift_detector` parses this file and compares it against the live Rust blueprints; no in-app canary test exists any more (SchemaCanaryTest and ExpectedSchema were deleted).

Reads:
`z.zndroid.db.reads` is the main place that queries tables, and every read in it is descriptor-based. It is NOT the only place: SchemaVersion.V0, InspectTable and the CHECK_SYNC fallback in TestTransactionReceiver still read columns by position (see MISSING_AND_STALE.md). Most reads return Result<T>; isMainMenuPage and isPageDisabled return Boolean and throw on failure.
- `getPageBlob(pageId)`
- `isMainMenuPage(pageId)`
- `getPageIsDisabled(pageId)` -> Result<Boolean>, read from `pages.page_is_disabled`
- `isPageDisabled(pageId)`
- `getBlocksForPageOrdered(pageId)` -> List<BlockMirrorRow>, ordered by (frac_position ASC, my_id_as_given_by_yrs ASC)
- `getMenuPages()` -> main-menu pages that aren't disabled
- `getDisabledPages()` -> `List<DisabledPageRow>` (`pageId`, `title`, `isMainMenuPage`), read from every title mirror row whose `page_is_disabled` is `"true"`

Table column creation functions:
newTablePages()
newTableClientLoveLetter()
newTableBacklinks()
newTableEveryBlockInExistence()
newTableKeyValueStorage()
newTableIncomingLoveLetters()
newTableLogs()

Row creation helpers:
newPageRow(pageId, isMainMenuPage, blobbedPage, version)
newBacklinkRow(pageThatHoldsLinkId, pageBeingLinkedToId)
newKeyValueItem(key, value)
newEveryBlockInExistenceRow(isTitle, isPartOfMainMenuPage, content, myIdAsGivenByYrs, idOfPageIBelongTo, fracPosition, meta)
newLogRow(timestamp, level, category, source, sessionId, message)
newIncomingLoveLetterRow(loveLetter, targetPageId)

LoveLetter library:
LoveLetterSketch - describes the user's intent. Variants:
EditBlock { text_edit, edit_target, target_page_id, block_id }
CreateNewBlock { position_to_insert, target_page_id }
CreateNewBlockWithId { block_id, position_to_insert, target_page_id }
RemoveBlock { block_id, target_page_id }
MoveBlock { block_id, target_page_id, new_frac_position }
DisablePage { page_id }
CreateNewPage { page_id, is_main_menu_page }
CreateGroup { group_start_block_id, group_end_block_id, target_page_id }
RemoveGroup { group_start_block_id, group_end_block_id, target_page_id }
MoveGroup { group_start_block_id, group_end_block_id, target_page_id }

## Groups (2026-12-14)

The web client got a groups feature, and Android now implements it (2026-12-14) as described below.

A group is two rows in a page's flat frac-ordered block list, a `group_start` and a `group_end` sharing a `group_id`; the rows between them are the children. No nesting. The role lives in the row's `meta` (one JSON string per row): start is `{"group_role":"start","group_id":"<id>","hide_group":false}`, end is `{"group_role":"end","group_id":"<id>"}`. `""` or non-JSON means a plain text block, which is what every Android row has (`meta = ""`), so Android rows read correctly on a web client.

Shared types that changed with it: `every_block_in_existence.meta` (last column, index 8), the 7th argument of `newEveryBlockInExistenceRow`, `meta` on the builder's `ExistingBlock`, `FinalBlock`, `EveryBlockInExistenceInsertCtx` and `ReconcileOp.Insert`, a new `ReconcileOp.UpdateMeta { block_id, new_meta }`, and the three new `LoveLetterSketch` variants at the end of the enum (order is frozen, bincode).

The builder exports `create_group`, `edit_block_meta`, `remove_group` and `move_group` through uniffi now (`uniffi_exports.rs`, thin `BuilderErr` wrappers like the rest). `PageBatcher` has `Entry.Meta`, `Entry.GroupCreate` and `Entry.GroupRemove`, with `editBlockMetaRequiresThreeDbActions`, `createGroupRequiresThreeDbActions` and `removeGroupRequiresThreeDbActions` in `executor/Operations.kt`.

Android's implementation (all mirroring web):
- `editor/group_structure.kt` is the pure port of `web_interface/src/group_structure.rs` (`kindOf`, `groupStartMeta`/`groupEndMeta`, `groupSpans`, `groupSpanContaining`, `groupIsEmpty`, `isCaretEligible`, `caretEligibleRowBelow/Above`, `textRowAbove`, `rangeTouchesExistingGroup`, `hiddenInCollapsedGroup`, `groupRowVisuals`, `groupsAreBalanced`).
- `BlockRow.meta` is carried: populated from `mirrorRows` in `PageSession.init`, kept in sync in `applyRemoteRowsNow` (a remote merge keeps group markers), and written by the hide toggle.
- `PageSession.onArrow` uses the caret-eligible neighbours. `onBackspaceAtStart` and `onDeleteBlock` mirror web's `on_merge_with_above` / `on_delete_request`: a group marker row never merges or deletes, the body-block guard counts only `Text` rows, and the merge target is `textRowAbove`. `deleteBlockById` callers (delete, merge, drag out in `onMoveBlockTo`) run `removeEmptiedGroups()`. `onMoveBlockTo` refuses a group marker as the moved row and a group_end as drop target (no group drag on Android).
- Group actions live on `PageSession`: `groupFromMarkers()`, `deleteGroupAtCaret(blockId)`, `toggleGroupHidden(startBlockId)`, with web's popups ("Place both markers first.", "Nothing to group.", "Cannot group: the range touches an existing group.", "The caret is not inside a group.", "Click into a block first."). The marker menu has a "Group" button; the special menu has a "delete group" keyword (opens a one-button screen, like web's `DeleteGroupButton`). (2026-12-20) The special menu also has a "new page" keyword (`special_menu/LinkToNewPage.kt`, same layout as `LinkToExistingPage.kt`): `ViewPage`'s `onFinishLinkingToNewPage` calls `actions.createNewPage(title, isMainMenuPage = false)` and then, on success, inserts `[[PageNav|<pageId>]]` at the cursor with `insertWikilinkAtCursor`; a failed create shows a popup. Keyword list is in `special_menu/core.kt`. Placing a marker in a group title is refused ("A marker cannot be placed in a group title.").
- Rendering is in `editor_host.html`: `zkHost.createBlock(id, text, titles, isTitle, rowKind)` takes `"start"` / `"end"` / `"text"`. A group_start gets a `.zk-group-header` with a `.zk-group-toggle` button at the editor's left; a group_end is a thin `.zk-group-end` box with no editor (EditableBlock mounts it as a `rowKind == "end"` box, never a CM editor, so `PageLoadTiming.expectBlocks` excludes group_end rows). `zkHost.setGroupFlags(json)` (from `Cm.setGroupFlags`, fed by `groupRowVisuals` in a ViewPage `LaunchedEffect`) sets `zk-hidden` / `zk-in-group` and the button text ("hide"/"show"). The toggle button posts `group_toggle`, handled by `PageSession.toggleGroupHidden`. Group rows get no `::` handle, and hidden children are also made non-editable.
- The web parser for the meta string is `web_interface/src/group_structure.rs`; the web actions are `web_interface/src/bbox_drag_reorder_container/main_for_group_actions.rs`.

Document operations:
Adding, editing, deleting, moving blocks and pages all go through the Rust builder and a Kotlin executor that mirrors it. There is no "DocEvents" package any more - AddBlock, EditTextInBlock, DeleteBlock and RemoveBlock are gone.

The layers are:
- builder (`rustlib.data_builder_...`): pure. Takes user intent, returns a ctx struct.
- executor (`z.zndroid.executor`): mirrors
  `executor_of_what_the_builder_built_.../page_executor` in Rust. One Kotlin function per operation, each calling `z.zndroid.executor.TableWrites` which mirrors `table_writes/*.rs`.
- actions (`z.zndroid.actions`): public entry points. `createNewPage`, `renamePage`, `editTitle`, `changeMainMenuStatus`, `disablePage`, `enablePage`, `moveBlockToAnotherPage`. Each takes `WriteLock`, then one `DbManager.withTransaction`, then one committed write. Anything that means "something went wrong" uses `GlobalPopupManager.showError`.
- `z.zndroid.WriteLock` is a process-wide Mutex. Only one writer at a time. Batcher flushes, actions, and cross-page moves all take it. It is not re-entrant: nothing inside a locked section may take it again (that deadlocks).

Editor:
`z.zndroid.editor` holds the page-scoped editing machinery. There is no BlockUiState or diffBuffer any more.

`z.zndroid.markdown_conversion` holds the CM6 editor: `edit.kt` (`applyChanges`), `keys.kt` (`decide`, `Intent`, `Decision`, `splitUtf16`), `cm.kt` (`object Cm`, `CmEvent`, `PageTitle` — the ONLY file that talks to JS), and `main_for_on_link_click/` (`mainOnLinkClick` plus one file per command, mirroring `main_for_on_link_click/*.rs`).

(2026-12-01) The block text has ONE owner: the CM6 document. Android mirrors web's `complex_state/page_input_queue` and `page_input_executor` one file per file, in `complex_state/page_input_queue/` and `page_input_executor/`. The `changes` event writes `row.textFieldValue.text`; the only thing that writes into CM6 is the reconcile item, under the two-part rule in `queued_input.rs` (app text differs from the last reported text AND the editor's own text equals it; otherwise the editor wins). There is no `LaunchedEffect(row.textFieldValue.text)` push and no `syncedWithCm` / `lastKnownText`; one mark per block, `lastTextReportedByEditor`, replaces them. (2026-12-05) The Android stand-in for web's content Effect is a `snapshotFlow` in `EditableBlock` watching `row.textFieldValue.text`: once that block's editor is registered, it queues a `ReconcileBlockWithContent` item whenever the row differs from `lastTextReportedByEditor`. It never writes into CM6 itself. That is the fix for the fast-typing corruption in `../../../docs/typing_corruption.md`; do not add a second path from Kotlin into `Cm.setText`.

Two pieces have no web counterpart and are easy to "fix" back into the corruption: `page_input_executor/ApplyEditorReportedText.kt` writes nothing (the report arrives before the `changes` event that owns the mirror), and every bridge read is nullable because `Cm.getText` / `getSelection` / `getSnapshot` post to the WebView instead of returning synchronously. Both are described in `INVENTED_ON_ANDROID.md`.

- `PageSession` owns the rows (`mutableStateListOf<BlockRow>`), the batcher, and the last caret request (`lastCaretRequest`, for headless callers). Every editing rule is a method here: `onInput`, `onEnter`, `onBackspaceAtStart`, `onDeleteBlock`, `onMoveUp`, `onMoveDown`, `onArrow`. The UI (`EditableBlock`) translates key events into these calls, with the deciding step in `markdown_conversion/keys.kt::decide` and the dispatch in `handleKeyIntent`. The dev-page ops checks drive the same methods headlessly. That's why the same rules apply to keyboard, soft keyboard and headless calls.
- `PageBatcher` holds an ordered queue of `Entry.Edit / Add / Delete / Move`. `push*` appends and re-arms a 500ms debounce (`debounceJob` is guarded by `debounceLock`, and `armDebounce` cancels only the delay coroutine while launching `runOneFlush()` in a separate coroutine so a later push cannot cancel an in-flight flush). `flushNow` cancels any pending delay and drains the queue first (under a per-batcher flush mutex), then takes `WriteLock`, then runs ONE `DbManager.withTransaction` walking the entries in order. Consecutive Edits are grouped per block and squashed with `combineGetdiffResults`; any non-edit entry flushes the pending edit run first, then does its op. This mirrors `write_pending_in_order` in the Rust batcher.
- On any failure inside the transaction, `PageBatcher` dispatches `GlobalPopupManager.showError` and `onFailed` on `Dispatchers.Main`, which makes ViewPage rebuild everything from the DB (destroy the old boss, build a new session). Only the failed batch is dropped: it was drained from the queue before the write. `flushThen(onSuccess)` runs `onSuccess` on `Dispatchers.Main` only when the flush succeeds. This is Android's replacement for web's `APP_LOCKED`, because a phone can't tell the user to "refresh the page".
- `flush` is `flushNow`. `flushAndDestroyAsync`, used from `PageSession.destroyAfterFlushAsync()` via `OpenPageRegistry.unregisterAndClose(session)` in `DisposableEffect.onDispose`, marks the batcher `closing`, flushes pending entries on the batcher's own scope, destroys the `BossOfYrs`, and destroys the batcher (cancelling its scope and refusing later pushes). `OpenPageRegistry.awaitPendingClose(pageId)` lets a newly mounted `ViewPage` wait for any in-flight dispose flush before reading the DB. `ViewPage.leavePage()` awaits `session?.flush()`, stays on the page (letting `onFailed` reload) if the flush fails, and guards against double-back. `ON_STOP` calls `session?.flush()`. On a reload, `PageSession.destroyAfterFlush()` joins `destroyAfterFlushAsync()`.
- `PageSession.applyRemoteRows(fetchMirror)` (used by `ApplyLetter.refreshOpenPage` after merging a remote letter) flushes pending local edits first (returning early if the flush fails), then invokes `fetchMirror` to read fresh mirror rows, and updates `rows` in place on `Dispatchers.Main` so existing `BlockRow` instances keep focus and IME state.
- `MoveBlock.moveBlockToAnotherPage` flushes any registered `OpenPageRegistry` sessions for both source and target pages before taking `WriteLock` (unregistered sessions such as `OpsChecks` scratch sessions flush explicitly).

Editor rules:
- Multi-block selection: ViewPage wraps the composed blocks in `SelectionContainer`, allowing cross-block text selection and multi-block copy via standard Android selection handles.
- Input: CM6 sends `CmEvent.Changes` in OLD-document coordinates. `EditableBlock` runs `markdown_conversion/edit.kt::applyChanges` against `row.textFieldValue.text`, then calls `PageSession.onInput` with a fresh `TextFieldValue(newText, selection = TextRange(head))`, which computes `text_diff.getDiff(old, new)`, `pushEdit`, update the state optimistically. (2026-11-30: `PageSession.computeDiff`, the hand-rolled fallback written while `getDiff` emitted `Insert`/`Delete` where `Replace` was correct, is gone; a `getDiff` bug is fixed in `text_diff`, not worked around here. See MISSING_AND_STALE.md "computeDiff removed".)
- Enter and multi-line input: hardware `Key.Enter` splits at the cursor when `selection.collapsed` (Shift+Enter is consumed and does nothing; non-collapsed falls through to `BasicTextField`). Text changes containing `\n` or `\r` (soft-keyboard Enter or multi-line paste) go to `PageSession.onMultiLineInput`, which normalizes `\r\n`/`\r`, splits lines into the current block plus new blocks below, preserves prefix/suffix text, and places the caret at the mapped line and offset.
- Backspace at position 0 with collapsed selection:
  - Title: consume, do nothing.
  - Above is the title: do nothing.
  - This block is empty: delete this block, focus the end of above.
  - Above is empty: delete above, keep cursor at 0.
  - Otherwise: append this block's text to above, delete this block, focus above at the join offset.
  This subsumes the "at least one body block" rule, so a page always keeps title + at least one body block.
- Arrow keys with a collapsed selection at the boundary (`decide` returns `Intent.NavUp` / `Intent.NavDown` only when `empty && head == 0` / `empty && head == docLen`; dispatched to `PageSession.onArrow`): Down at end -> focus start of next block; Up at pos 0 -> focus end of previous block. Shift or a non-collapsed selection skips this.
- Move Up / Move Down via the block action menu (tap the `::` handle; it is a plain clickable, not a long-press). The menu's H1 and Todo buttons are placeholders that do nothing. Title can't move, nothing moves above it (`canMoveUp` requires `index >= 2`; `canMoveDown` requires `!isTitle && index < rows.size - 1`). Uses the OPEN boss.
- Focus via `focusAtStart` / `focusAtEnd` / `focusAtPos` in `complex_state/page_input_queue/Focus.kt`, each returning a `CaretDestination.PlaceCaretAt` that `page_input_executor/PlaceCaretInBlockOnceItsEditorIsReady.kt` applies: reconcile, clamp the offset, `Cm.setSelection` + `Cm.focusKeepCaret`, request Android focus, `Cm.scrollBlockIntoView`, then log one line (`caret placement ... landed=... cmHasFocus=...`) instead of waiting for focus. There is no retry loop; the bridge queues the call until CM6 is ready.
- The scroll to the focused block lives in caret placement, not on the block's focus event (2026-12-12). Every tap on a block focuses it, so scrolling from `EditableBlock.onFocused` made each tap jump the page as soon as the keyboard shrank the viewport. `PageScroll` and `EditableBlock`'s `pageScroll` parameter were deleted 2026-12-18.
- Load: build the boss with `docFromSnapshot(blob, userId, pageId, now)`. Rows come from `getBlocksForPageOrdered`. If there's no non-title row, queue an empty body Add. If there are no rows at all, `showError`, and the page still opens with an empty list (the session is set anyway; there is no explicit missing-title check and no reload button). A fresh page (exactly two rows, the second empty) queues focus on the body block at position 0.
- Leave: always flush. Top-bar arrow, system BackHandler, lifecycle ON_STOP, DisposableEffect.onDispose (async).

Navigation:
- `createNewPage(name, isMainMenuPage = true): Result<String>`: one transaction, returns the new page id. `createPage(isMainMenuPage, sessionId)` builder, `insertPageRequiresThreeDbInserts`, load the boss from the fresh blob, `editBlock` on the title block with `getDiff("", name)`. Despite its name, `insertPageRequiresThreeDbInserts` does four inserts (page, title block, body block, love letter), so a new page emits two love letters (CreateNewPage, then EditBlock); web emits one. (2026-12-20) `isMainMenuPage = false` is what the special menu's "new page" uses, so the page does not appear on NavPage. Callers: `NavPage`/new page popup (default true) and the special menu (false).
- `renamePage(pageId, newTitle)`: finds the title block via the mirror (not via yrs ordering). Sends `Replace(currentTitle, newTitle, 0)` explicitly. This used to be a workaround for a `text_diff.getDiff` bug that no longer exists — `getDiff` returned `Insert` instead of `Replace` on unequal-length replacements until 2026-11-30; it now emits `Replace` correctly. Sending `Replace` directly is still fine for a rename. Used by the dev/e2e `rename_page` command; the UI goes through `editTitle`.
- `editTitle(pageId, newTitle)` (2026-12-20): mirror of web's `edit_title` / `edit_title_for_page`. Finds the title block via the mirror, loads the page's yrs doc, sends `getDiff(old, newTitle)` through `editBlock` (no readback), then `kickSend()` and `notifyMenuTick()`. Called on every input of the edit-page menu's title field.
- `changeMainMenuStatus(pageId, inMainMenu)` (2026-12-20): mirror of web's `change_main_menu_status`. Guard: `isMainMenuPage(pageId) == inMainMenu` is a no-op. Builder `changeMainMenuStatus(pageId, inMainMenu, sessionId)`, executor `changeMainMenuStatusRequiresThreeDbActions` (writes `pages.is_main_menu_page`, the title row's `is_part_of_main_menu_page`, inserts the `ChangeMainMenuStatus` letter), then `kickSend()` and `notifyMenuTick()`. The flag is not yrs data. "Remove from menu" in the edit-page menu calls it with `false`.
- `disablePage(pageId)`: skips if already disabled (mirror check, then `pages.page_is_disabled`), `disablePage` builder (page id + session id only), `disabledPageRequiresThreeDbActions` (writes `pages.page_is_disabled = "true"`, marks the mirror rows, inserts the love letter). Nav lists only enabled main-menu pages, in whatever order the mirror query returns (no sort anywhere), as clickable plain-text title rows separated by `HorizontalDivider`s with an eye (hide) button on the right (see the 2026-11-20 UI port section; no Rename or Admin buttons on `NavPage`). After a create, `NavPage` scrolls to the last row. The eye button (content-desc `Hide <title>`) hides the page after a drop animation by calling `disablePage`; it means disable, not hard delete, and there is no confirmation dialog any more. The New Page dialog displays failure messages inline inside the dialog (in addition to `GlobalPopupManager.showError`) and disable dismissal/re-submit while in flight. If the page being disabled is the one currently open, the user gets a popup and keeps working.
- `enablePage(pageId)`: the mirror of `disablePage`, same three DB writes with `false` (`pages.page_is_disabled = "false"`, marks the mirror rows, inserts the love letter). Skips if the page is already enabled. Reached only from the dev-only Disabled Pages screen (see `INVENTED_ON_ANDROID.md`). The Kotlin function shares its bare name `enablePage` with the imported Rust builder; they differ by arity (one arg vs two), the same shape `disablePage` already has. `kickSend()` after the commit, like the others.
- `hardDeletePage(pageId)` in DbManager is dev-only. Used by ops checks for scratch-page cleanup. It deletes the page's mirror rows, both backlink directions, and its `client_love_letter` rows. Takes no `WriteLock`. The dev page's "Wipe all page data" does not use it (it deletes rows from four tables directly).
- `page_id` is the stable identity and never changes during rename.
- Title is the content of the block whose mirror row has `is_title = "true"`. Not the first block in yrs order.
- Empty title blocks display "Untitled" in a muted colour in `NavPage`.

Session id:
`SessionManager.initialize` reads the stored id, sets `currentSessionId` to that + 1 synchronously, and persists the new value. Navigation does not bump it, and `MainActivity` no longer registers a destination-changed listener. A read error or unparsable stored value shows an error popup and leaves the counter where it was rather than resetting it to 0, so ids already written to `client_love_letter` are not re-issued. `StorageAccess.setValue` writes to the DB first and updates `FastStorage` only after that succeeds, so the first write for `session_id` takes the insert path (previously it read FastStorage first and always took the edit path, which likely updated zero rows).

UI port from the lab (2026-11-20). Zakke's asks are in LAB_WISHES.md. The lab is the separate project `android_labs` (package `com.example.feellabs`); its code was PORTED, not mounted. Steps 0-2 were verified in e2e; steps 3-7 only compile (build green), nothing was run on a device or in e2e.
- Theme: `ui/theme/Theme.kt` is always dark and uses the lab palette. `FeelColors.kt` holds `FeelColors`, `DarkFeelColors`, `LocalFeelColors`, `LocalReducedMotion` (true when the system animator scale is 0; animations skip then). `Motion.kt` holds the easings (`easeOut`, `easeSpring`, `easeFall`). The palette is also mapped onto the Material3 scheme, so Material screens get it too. `ui/theme/Primitives.kt` has `Btn`, `BtnAccent`, `Label` (Label UPPERCASES its text; don't use it where e2e needs exact text).
- Popups: `components/GlobalPopup.kt` is the lab toast stack (bottom end, max 4, info 3.2 s, error 5 s, same message coalesces). API unchanged (`GlobalPopupManager.show/showError`). A tap on an info toast dismisses it; a tap on an error toast expands it in place instead (full width, the message in a scrollable block, no countdown bar, the timer ignored while open) and the next tap closes it (2026-12-12). Each toast is ONE accessibility node with content-desc `popup|<error|info>|<message>`. The e2e harness reads popups from the logcat tag, not from this node; `android_e2e/support/ui.py` popup helpers read that node and are Appium-era. The frame loop runs only while a toast is still counting down, so an expanded toast alone requests no frames.
- NewPagePopup: lab look (scrim, panel near the top, big accent title drawn letter by letter with a shake per inserted letter, small real text field below). The big title is display only (semantics cleared); the real EditText is the only text node. The "Type a title" placeholder bug is fixed (letters live in a `mutableStateListOf`). e2e contract: text "New Page" exactly, one EditText, button "Create".
- Settings: cog (`CogButton`, content-desc "Settings") in the NavPage top bar opens route `settings` (`MainPages/SettingsPage.kt`). Debug builds show a DEVELOPER section with rows Recovery, Database Inspector, Dev Tools, Import / Export, Disabled Pages (they used to be buttons on NavPage). Release shows "Nothing to configure yet."
- NavPage rows (`MainPages/NavRow.kt`): the "X" and the "Delete Page" dialog are gone. Eye button (content-desc `Hide <title>`) = hide the page (`disablePage`, data stays). Press: eye closes and the row dims; 1.5 s later the row plays the lab Drop (lift 200 ms, fall 300 ms with 3 deg tilt, fade, 120 ms pause, 120 ms collapse); only then `disablePage` runs and the list refreshes. Pressing the eye again before the drop starts cancels. If `disablePage` fails: error popup, row springs back. (2026-12-20) There is no pen button. Tap on the title opens the page; holding the title opens the edit-page menu (`MainPages/EditPageMenu.kt`, port of web's `EditTitleMenu`, Android's way to open it where web uses the pen): title field (starting text once, every input calls `editTitle`), "Remove from menu" (`changeMainMenuStatus(false)`), "Delete page" (`disablePage`), "Cancel". It replaced the 2026-11-30 `RenameDialog`.
- Block layout (2026-12-12): there is no physics engine any more. Every block is an ordinary div in normal document flow inside the shared host WebView, so the page scrolls as one document. The host page builds each block's editor top-down from its own queue, one per frame, so the first block is typable long before the rest are built; a block that arrives in an idle page is built synchronously. Page order is pushed by `Cm.setOrder` from ViewPage's `SideEffect` (reading `PageSession.rows`); a move re-lands instantly, because only the DOM position changes. Focus scrolling is `Cm.scrollBlockIntoView`, which reads the block's box with `getBoundingClientRect`. The delete drop and the indent transition are both gone; the nav page's Drop animation is untouched.
- e2e harness changes (`android_e2e/support/flows.py`): `open_settings` taps the cog; `open_dev_tools` goes cog then Dev Tools; `go_back_from_dev_tools` goes back twice; `delete_page` and `cleanup_test_pages` tap the eye (`Hide <title>`) and wait up to 10 s; `_row_sibling` and `rename_page` are stale and unused.

Logging (z.zndroid.log):
Modular system for background logging and database persistence.
Logger.kt: Engine using Dispatchers.IO. Writes to Logcat and `logs` SQLite table.
  - Outside transaction: inserts log directly into SQLite.
  - Inside transaction: buffers in `DbTransactionElement.logBuffer`. On commit, drops buffer. On rollback, flushes buffer to `logs` table outside failed transaction. The transaction is found through the coroutine context (`DbManager.DbTransactionElement`), so a thread switch inside a transaction still routes to the right buffer. `Logger.i/w/e/log` and `ViewPageLogs.*` are `suspend` because of that. Under the e2e external transaction nothing is buffered at all.
  - Source parameter (file/class/function) is passed explicitly at call sites.
  - `logScope` has a `SupervisorJob`, so a failed write does not cancel the scope. A failed write is reported to Logcat.
ViewPageLogs.kt: Feature-specific helpers (logPageInit, logPageLoadSuccess, etc.). In practice these are the only log calls in the app: `ViewPage` calls three of the five helpers, so the `logs` table holds only page-open and page-load lines, and nothing logs inside a transaction today (grep 2026-11-13, including direct `Logger.log(` calls).
LogDateHelpers.kt: Unix timestamp conversion for query ranges. Returns milliseconds in the device's zone, matching `LogEntry.timestamp`.

## Server sync

Android talks to `zakken_server` over a websocket. The wire is Rust behind uniffi. The Kotlin business logic mirrors web's `cqrs_state_synchronization/web_interface/src/owner_of_interacting_with_server/` one file per file.

Rust layers (shared with web unless noted):
- `zakken_server/client_internals/shared_internals/` — router, request IDs, pending replies, conn_status, drift_version. `socket_web.rs` runs on WASM, `socket_android.rs` on Android (tokio-tungstenite).
- `zakken_server/client_internals/server_link/` — uniffi wrapper, Android-only. Exposes `ServerLink` object, `LinkListener` foreign trait, all reply types, `setDriftVersion` / `getDriftVersion` / `fingerprintOfBlob` / `newDriftVersion`.
- `zakken_server/shared/server_protocol/` — Request/Response/payload types. Serde only, no uniffi.

Kotlin files under `z/zndroid/sync/owner_of_interacting_with_server/`:
- `Core.kt` — `connectToSocket()` reads `server_url` from `key_value_storage` (mints `ws://127.0.0.1:3000/ws` on first run), calls `ServerLink.connect`, spawns auto-reconnect / drift-changed / sender / receiver loops.
- `Login.kt` — login/register, `afterLogin` adopts the server's drift version, `enterLonewolf` when mismatched.
- `SendLoop.kt` — drains `client_love_letter` oldest-first, sends, deletes on ok. Triggered by `kickSend()` (`actions/Kick.kt`, a Conflated `Channel`).
- `ReceiveLoop.kt` — handles pushed letters and pulls unsent after login. `applyLetter` returns `UnknownPage` → `recoverUnknownPage` fetches the page, applies it, then re-applies the letter.
- `ApplyLetter.kt` — applies a `LoveLetter` to yrs + mirror. Never writes back to `client_love_letter`. (2026-12-05) Holds the editing lock (`complex_state/EditingLock.kt`) around a merge into an open page, and if the db write fails after the merge landed in that page's live doc, marks the session (`PageSession.docIsAheadOfTheDb`) and asks ViewPage to rebuild it from the db without flushing the queued edits. See `INVENTED_ON_ANDROID.md` and `PAGE_INPUT_QUEUE_HANDOVER.md`. (2026-12-20) One builder + executor per letter kind, mirroring web's rewritten `main_for_applying_love_letter_from_server_to_app.rs`: the old Rust merge-plan layer (`buildMergeBlob`/`buildMergeNewPage`/`executePlan`) was removed. A blob letter goes through `editExistingPage` + `editExistingPageRequiresDbActions` and then `fixIfMismatch` (new `MirrorFix.kt`, port of web's `diff/check_diff.rs` + `diff/fix_if_mismatch.rs`), which rebuilds the page's mirror rows from the yrs doc when they disagree. A new page goes through `createPageFromReceivedSnapshot` + its executor + `fixIfMismatch` on a throwaway `docFromSnapshot`. Disable/enable and `ChangeMainMenuStatus` use their `*FromReceivedLetter` builders (`changeMainMenuStatusFromReceivedLetterRequiresDbActions` does the two flag writes). `Importer.rebuildPage` uses `createPageFromReceivedSnapshot` too.
- `Bootstrap.kt` — `startOverFreshGuard` pulls everything from server once when local has no pages.
- `Reconcile.kt` — `loadAndClassify` / `verifyNothingChangedSinceMount` / `sendReconcileBatch`. Called from `Recovery.kt`.
- `Recovery.kt` — glue for the recovery screen. Offers "server wins" reconcile and "wipe self and adopt server". Debug builds also get "wipe server".
- `SeenLetters.kt` — in-memory set + `seen_server_letters` persistence, dedupes pushed letters.
- `SpontaneousInbox.kt` — Channels that carry Rust-callback-thread pushes to the coroutine loops.
- `KeyValue.kt`, `ConnState.kt`, `SyncListener.kt` — support.
- `NeedsReconcile.kt` — persisted "do not sync" flag, separate from `ConnState`. `syncMayRun()` reads it. Set by import; cleared by the two recovery paths that end in a fresh server pull. Loaded by `MainApplication.onCreate` before `connectToSocket`.
- `MainPages/RecoveryPage.kt` — the recovery screen, reached from `NavPage`'s lonewolf banner (or from the same banner when `needsReconcile` is true while connected). Startup order and URL choice are in `APP_STARTUP_AND_SYNC_BOOT.md`.
- `editor/OpenPageRegistry.kt` — tracks which pages have a live `ViewPage` open. A letter for an open page merges into the live doc; otherwise it's deferred.

Storage keys (all in `key_value_storage`):
- `server_url` — full websocket URL. Auto-minted.
- `server_user_name` — the name registered/logged in with.
- `client_drift_version` — the drift version the client is on. Mismatch → lonewolf.
- `should_i_drift_popup` — flag so the lonewolf popup shows once.
- `needs_reconcile` — "true" when the local dataset must not sync (currently only set by import). Loaded at startup; see `NeedsReconcile.kt`.

Manifest:
- Main: `INTERNET` permission.
- Debug: `usesCleartextTraffic="true"`. No TLS feature; `ws://` only, `wss://` would need one.
- Dev setup: `adb reverse tcp:3000 tcp:3000` + default `ws://127.0.0.1:3000/ws` just works. LAN dev: overwrite `server_url` with the PC's IP.

Verified 2026-11-15: connect, login, receive queued letters, apply, ack. Recovery UI exists (lonewolf banner → `RecoveryPage`, server-wins reconcile, wipe-self, debug wipe-server); reachable only while Lonewolf / LonewolfAndOffline. ViewPage merges remote edits into the open doc via `OpenPageRegistry`. Unverified end-to-end: send path, two-client visibility, drift/reconcile, wipe.

AI Lab (z.zndroid.lab):
Experimental UX testing ground, isolated from production code.
Rules: See AI_LAB_RULE.md. Modular folder structure in experiments/.
Core: `LabNavigator` (lab/core/LabNavigator.kt: routes Production and ScrollLab, plus undo-bar and multi-select toggles) and `LabContainer` (lab/core/LabManager.kt: overlays and the smart button). Experiments: scroll, selection, undoredo. NOT MOUNTED (2026-11-13): `MainActivity` uses `MainContainer`, not `LabContainer`, so none of this is reachable from the app today (see MISSING_AND_STALE.md). The undo bar is a mock (empty click handlers) and the selection overlay only draws a trail.

Dev Tools page (nav button and the `test_results` route are both gated by BuildConfig.DEBUG; the page class compiles into release but is unreachable):
Replaces the old "Internal Test Suite". Route is still `test_results`. It is reached via the cog on NavPage, then Settings > Developer > "Dev Tools" (no longer a NavPage button).
- `DevCheckRegistry.checks` is the one list of checks. `DevToolsPage` runs them sequentially.
- Each check logs `Log.i("DevCheck", "id=<id> status=<PASS|FAIL|SKIP> detail=<first 4000 chars of the check's message>")`.
- The last line is `Log.i("DevCheck", "summary pass=N fail=M skip=K")`. The e2e harness reads `pass` and `fail` from that line.
- Sections: schema.* (blueprints, canary, live DB), migration, session.monotonic, mirror.vs_yrs, outbox.integrity, outbox.replay, ops.*, client_vs_server (reserved, reports `SKIP`). `mirror.vs_yrs` checks agreement without enforcing a 2-block minimum (the 2-block minimum is an editor guard tested by `ops.delete_rules`; historical disabled pages may have 1 block). `outbox.replay` skips on an empty outbox or when no page retains its `CreateNewPage` genesis letter, and otherwise replays from the retained `CreateNewPage` snapshot plus subsequent letters in `id ASC` order.
- Actions section (wipe / seed) is separate from "Run all". Not part of the pass/fail count. Wipe and seed run on a single tap with no confirmation.
- Tapping a check card toggles its detail (when there is one); a separate Run button on the card runs that check. The check's real detail (`errorContext`) is on a second logcat line, `id=<id> st=<status> stack=<first 8000 chars>`; read failure detail with `adb logcat -d -s DevCheck:V`.

## Native libraries and bindings

`./update.sh` (in android_app/) copies the Rust build outputs into this tree: `.so` files into `app/src/main/jniLibs/arm64-v8a/` and `app/src/main/jniLibs/x86_64/` (for physical phones and x86_64 Android emulators), and the generated UniFFI Kotlin into `app/src/main/java/` (`com/z_db/android_mascot`, `rustlib/*`, `uniffi/protocol`). vec_embed_android's `libvec_embed_android.so` and the NDK's `libc++_shared.so` (ONNX Runtime links it) go to jniLibs the same way; the model files are `app/src/main/assets/embed_model/`, not managed by update.sh. It deletes and recreates those Kotlin folders every run, so never hand-edit generated files there. It patches package names with sed (`uniffi.my_yrs_lib` and `uniffi.text_diff` become `rustlib.*`), fails if a source file is missing (the matching `build_android.sh` must have run first; `../build_all_android.sh` builds all ZakkeN crates and `z_db`, then runs `update.sh`), and prints "a change was made" or "nothing changed". Hashed `libmy_yrs_lib-<hash>.so` files come from the `client_table_blueprints` output and are removed and recopied each run.

Both arm64-v8a and x86_64 are supported, minSdk is 31, compileSdk and targetSdk 37. Build tooling (gradle/libs.versions.toml): AGP 9.3.3, Kotlin 2.2.10, Compose BOM 2026.02.01, navigation-compose 2.10.0. JNA is hard-coded in app/build.gradle.kts as 5.16.0 (aar); the catalog's 5.19.1 entry is unused. `build_and_install.sh` runs `:app:assembleDebug`, targets physical devices if connected, falls back to connected emulators if no physical device is present (or honors `ANDROID_SERIAL`), installs with `adb install -r`, and exits non-zero if the `z.zndroid.debug.BEGIN_TEST_TX` receiver is not registered.

## End-to-end testing

The app is tested by a cross-client harness at `../android_e2e/`: a
Rust orchestrator starts the real server and serves the web app, the web
client runs in Playwright, and Android is driven over adb only (no Appium).
The old Appium suite lives under `manual_tests/` and is not the live one.
Run the live suite with `cd ../android_e2e && ./local_cargo.sh run`
(`run-ui-tests.sh` is the old Appium one); editor tests must go through the
command bus's step runner, described in `E2E_ACTION_SYSTEM.md`.

(2026-12-20) The between-module fixture `world.reset_world(web, android)` fresh-starts Android every module (`android.fresh_start()` unconditionally), so no focus, IME attachment or composition carries over from the previous module. `world.reset_world_under_live_android` is the variant that leaves the app running, for tests that started it themselves. The app itself does handle `TheWorldWasReset` (`ReceiveLoop`/`Recovery` wipe local and pull from server; `worldResetTick` increments). `E2eReceiver` `client_state` returns `world_reset_count` from `z.zndroid.sync.owner_of_interacting_with_server.worldResetTick`, which is how a test proves Android handled the push. Older docs that say Android recovers from `TheWorldWasReset` on its own are superseded for the between-module fixture only: that fixture no longer relies on it, the in-app code is unchanged.

The marker badge intermittent failure (test_004, marker badges missing on Eggs) is not fixed; cause, logs and what was tried are in `../../../docs/test4_issues.md` at the ZakkeN root. The temporary probe code used to hunt it (E2EMARK / E2EMarkers / setMarkersOldProbe / `__e2eComp`) was removed on 2026-12-20 from `markdown_conversion/cm.kt`, `MainPages/ViewPage/EditableBlock.kt` and `E2eActionRunner.kt`.

The Appium-era paragraphs below describe `manual_tests/`. They are kept
because the external-transaction receiver they describe is still in the
app, but nothing in the live suite uses it.
Three tests:
- `test_multiple_blocks` and `test_page_lifecycle`: user-visible flow tests.
- `test_dev_checks`: navigates to Dev Tools, taps "Run all checks", reads the `DevCheck summary` log line, asserts `fail=0`. If a check fails, the pytest output shows each failing check's id and one-line message only; the full detail is on the `st=... stack=` logcat line.

Both user-visible flow tests and the dev-checks test run inside one external transaction opened by `TestTransactionReceiver` (debug-only broadcast receiver); teardown rolls it back. Removing or gating this receiver makes setup fail after a 20 s wait ("BEGIN_TEST_TX did not report OK"), and the report is marked session failed.

Popup severity: `GlobalPopupManager.show(msg)` (informational) vs `showError(msg)` (error, prefixed `ERROR:` in the snackbar and logged as `Log.e`). Harness reads popups from logcat tag `GlobalPopup` because snackbars render behind Dialog windows. The logcat lines are written only when BuildConfig.DEBUG. The harness fails any step during which a `GlobalPopup` line was logged, whether it came from `show` or `showError`, so an informational popup fails an e2e test too. Both are fire-and-forget over an unbounded `Channel`, so a popup requested before `GlobalPopup()` first composes (or during activity recreation) is queued and shown by the next collector rather than dropped; `collect` (not `collectLatest`) means back-to-back popups queue rather than replace. Popups are the lab toast stack (accent for info, danger colour for errors), see the 2026-11-20 UI port section; the old Snackbar and its "Dismiss" button are gone. Rule: anything that means "something went wrong" is `showError`.

The `CHECK_SYNC` broadcast still works: `am broadcast -a z.zndroid.debug.CHECK_SYNC --es pageId <page_id>` runs `z.zndroid.Tests.CheckIfTablesInSync.checkPageSync(pageId)` and logs `SyncCheck page=X synced=true/false total=N mismatches=M`. Nothing currently calls it. Kept for future logic tests.

E2E commands:
- `cd ~/ProgStuff/ZakkeN/android_app && ./build_and_install.sh` (builds and installs)
- `~/ProgStuff/ZakkeN/android_e2e/run-ui-tests.sh` (runs the three old Appium tests under `manual_tests/`)
- Do not edit anything under `../android_e2e/` unless the task is explicitly about the harness. If a test is wrong, report it to the human.
- `./gradlew test` runs the tests listed in `RegisterTests` (`app/src/main/java/z/zndroid/Tests/RegisterTests.kt`). Tests that need the native libs (anything touching `client_table_blueprints`) skip on the host JVM.

Editor rules (CM6, 2026-11-25):
- The "Input" and "Enter and multi-line input" bullets above describe the pre-CM6 `BasicTextField` path. Their rules still hold; their entry points moved. CM6 in a per-block WebView emits `CmEvent.Changes` in old-document coordinates; `EditableBlock` runs `markdown_conversion/edit.kt::applyChanges` against `row.textFieldValue.text` and calls `PageSession.onInput` with `TextFieldValue(newText, selection = TextRange(head))`, which runs `text_diff.getDiff` + `pushEdit` + optimistic shadow update. `PageSession.onMultiLineInput` is not reachable from the CM6 path; only headless ops can call it.
- Enter: `markdown_conversion/keys.kt::decide("Enter", anchor, head, docLen, ranges, isTitle, text)` returns `Intent.EnterWithoutSplit` (title, or docLen == 0, or text.isBlank()) without consuming, so CM6 inserts the newline into the same block; or `Intent.Split { before, after }` (non-title, non-empty, single range), consumed, dispatched to `PageSession.onEnter(idx, minOf(anchor, head))`. There is no `BasicTextField` fall-through and no `Key.Enter` preview handler any more.
- Arrow keys: `decide` returns `Intent.NavUp` only when `empty && head == 0`, and `Intent.NavDown` only when `empty && head == docLen`; dispatched to `PageSession.onArrow`. Shift, or a non-collapsed selection, is not consumed (CM handles it).
- Focus: a caret request is applied by `page_input_executor/PlaceCaretInBlockOnceItsEditorIsReady.kt` with `Cm.setSelection` + `Cm.focusKeepCaret` instead of `row.focusRequester.requestFocus()`. `BlockRow.focusRequester` and the `requestFocus()` calls left inside `PageSession.onBackspaceAtStart` and `onDeleteBlock` are now no-ops (wrapped in `runCatching`); removing them is cleanup, not a behaviour change. Section 1 does not do that cleanup.
- `markdown_conversion/main_for_on_link_click/mainOnLinkClick(command, rest, onOpenPage)` is the entry point for `[[command|rest]]` clicks. `onOpenPage` is a callback passed from `MainActivity` -> `ViewPage` -> `EditableBlock`, not a global router. `Install x` / `Install y` / `Install c` / `Install all things` are placeholder commands (log + popup). `PageNav` opens the page whose id is after the `|`.

(2026-11-25, supersedes the indent-transition sentence in "Editor animations" above.) The indent transition (22dp to 0, 500 ms, -5.5dp at 200 ms) now plays when a single >10-char input lands in an EMPTY non-title block. `PageSession.onInput` condition is `old.text.isEmpty() && newValue.text.length > 10`. Typing char-by-char never fires it (the first keystroke takes the block out of "empty" before it is 10 chars long). A >10-char paste or IME word commit does fire it.

(2026-11-25) The backlinks CRDT table is gone. Web commit 8ae8ab9b removed `tbl_backlinks` from `client_table_blueprints` and the yrs_backlinks crate; Android follows. `SchemaVersion.LATEST` became `V5` at that point (superseded by V6; see the top of this file). `V4.updateOnce` drops the physical `backlinks` table on upgrade. `Version5.kt` is a frozen snapshot of V4's tables minus `backlinks`. `TableDescriptors.kt` has no `BacklinksTableSchema`. `schema_drift_detector/src/registry.rs` has no backlinks Entry. `Recovery.LOCAL_DATA_TABLES`, `DbManager.hardDeletePage` and `Tests.Actions.wipeAllPageData` no longer name the table. Backlinks will eventually be a computed query that scans every block for `[[...|id]]` syntax, not a CRDT.

## Emulator and debug server URL override (2026-11-30)

- An x86_64 emulator `e2e_x86` (`emulator-5554`) runs the app; install with `./install_on_emulator.sh [--launch]`. The x86_64 libs load and connect/login/pull works there. Always pass `-s emulator-5554` to adb. Details and the boot command are in `TESTING_ON_PC.md`.
- `Core.kt::connectToSocket` now picks the url as `serverUrlOverride() ?: stored ?: mintServerUrl()`. `serverUrlOverride()` is defined per build type: `src/debug/.../ServerUrlOverride.kt` reads `/data/data/z.zndroid/files/server_url_override` (null if absent, throws if it does not start with `ws://`, logs `SyncCore: using server url override: <url>`), and `src/release/.../ServerUrlOverride.kt` returns null. The override is never persisted to `key_value_storage`. The e2e harness writes it with `run-as` and pairs it with `adb -s emulator-5554 reverse tcp:<port> tcp:<port>`.
- The "Dev setup" line under Server sync still holds for the phone. The emulator should use the override, because `SERVER_URL_DEFAULT` from `local.properties` points at the PC's LAN IP.

## E2E command bus (2026-12-01)

The tester asks the app questions over a debug-only broadcast receiver,
`app/src/debug/java/z/zndroid/E2eReceiver.kt` (action `z.zndroid.debug.E2E`,
registered in `app/src/debug/AndroidManifest.xml`). One broadcast names a
command; the reply is JSON written to `files/e2e_out/<req>.json`. Every call
answers, including an unknown command, so a tester typo fails fast instead of
hanging the poll.

Commands: `ping` (contract number plus the implemented command list),
`conn_state`, `client_state`, `pages`, `blocks {page_id}`, `focus_block
{block_id, offset?}`, `kv {op,key,value}`, `enter_lonewolf`, `outbox`.

(2026-12-01, contract 2.) The bus now also carries a whole script of
editor actions in one broadcast, which is the only way to make two edits
inside one 500 ms batcher window: `run_steps`, `await_page_ready`,
`await_block_text`, `editor_state`. `focus_block` now answers only once
the view and CM6 actually hold focus. See `E2E_ACTION_SYSTEM.md` for the
step vocabulary, the pacing modes and the event counters.

`focus_block` reaches a block's live WebView through
`app/src/debug/java/z/zndroid/editor/E2eEditorRegistry.kt` (release has a
no-op stub), which `EditableBlock`'s `DisposableEffect` fills in.

(2026-12-14.) Groups and dev checks on the bus. `marker_action` takes `op`
`"group"` besides copy/cut/delete (the marker menu's Group button). Three more
commands: `toggle_group {block_id, page_id}` (the group header's toggle button),
`delete_group_at_caret {block_id, page_id}` (the special menu's "delete group"
row), and `group_state {page_id}`, which answers the rows the group rules read
- `index`, `block_id`, `text`, `is_title`, `kind` (`text`/`start`/`end`),
`group_id`, `hide_group`, `hidden` - plus the spans. `run_dev_check {id?}` runs
one `DevCheckRegistry` entry or all of them and answers `{results:[{id, name,
status, message, detail}]}`; it is in `LONG_COMMANDS`.

An uninvited `GlobalPopup` line fails a run, so a test that wants a refusal
reads the log itself. `logcat.popups()` matches the threadtime form that
`logcat.dump()` actually asks for (`12-14 19:15:18.237 16471 16471 I GlobalPopup:
message`) - the older regex wanted the brief form `I/GlobalPopup(n): message`
and so never matched anything, which no test noticed while every one of them
only asserted the list was empty.

The Python client is `android_e2e/tester/support/android/app.py` —
`cmd`, `pages`, `blocks`, `focus_block`, `kv_get` / `kv_set`, `enter_lonewolf`,
`outbox_size`, plus `marker_*`, `toggle_group`, `delete_group_at_caret`,
`group_state`, `wikilink_labels` and `run_dev_check`. Its `require()` skips a
test on a missing command; `E2E_STRICT_CAPS=1` turns that into a failure. Tests
using it: `test_003_typing.py` (typing matrix plus real-IME phase),
`test_004_markers.py` (which builds its list through the same step runner),
`test_017_groups.py`, `test_018_dev_checks.py`, `test_019_double_tap_marker.py`
(tap / double_tap / press_menu_button) and `test_020_wikilink_title.py`
(`wikilink_labels`).
What went wrong with typing through it, and the fix, is in
`../../../docs/typing_corruption.md`: two owners of each block's text, with
the Kotlin copy pushed back into CodeMirror while it lagged. Fixed
2026-12-01 by mirroring web's page input queue.
