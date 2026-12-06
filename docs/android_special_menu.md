# Android special menu

Written 2026-11-29. The last check against the code was this session.
Re-checked 2026-12-01: the title search is FTS5-backed now (parity with web's
`search.rs` landed 2026-11-25), so any claim below that Android does not use
FTS5 is stale. `Reads.searchPageTitles` uses `DbManager.searchFts5` for
queries of three characters or more and a substring fallback below that.

Re-checked 2026-12-06: the marker spike was ported to the web client. It has
since been ported to Android as well; see "Markers, ported" at the bottom of
this file and `docs/editor.md` under Markers.

Partly shipped. Double-tap on a block opens an overlay, the keyword
field accepts "link to existing page", the title picker searches page
titles, and picking one inserts a wikilink at the cursor. That much is
wired into ViewPage.kt and lives in
android_app/app/src/main/java/z/zndroid/MainPages/special_menu/.

What is not shipped:

- New page. MenuOption.MakeNewPageAndLinkToIt renders a "todo" line.
  Web has the same stub.
- ~~The marker spike.~~ Shipped on Android 2026-12-06, after web. Two
  markers placed at cursor positions, selection highlighted across blocks,
  and copy / cut / delete over that span. See "Markers, ported" below.

The marker spike mattered because Android's native text selection is
poor, and continuing a selection across blocks is hard when the blocks
are owned by rapier2d. The lab's approach was to put two independent
markers at cursor positions and derive the selection from the cascade
document order, rather than trying to make one continuous selection.

Where the lab version was: the old android_labs project, now at
~/ProgStuff/zakken_spikes/android_labs/special_menu/. Its marker code
was MarkerLogic.kt (TextMarker, SelectionAction, deriveSelection,
shiftMarkerOnEdit), MarkerVisualTransformation.kt (badge and highlight
rendering without touching the raw strings), CenteredOverlay.kt (the two
page popup) and MainActivity.kt (state, double-tap, dispatch).

Files the port would touch in android_app: EditableBlock.kt for the
visual transformation and marker focus tracking, CascadeController.kt /
CascadeColumn.kt for block order and removal during cut and delete,
ViewPage.kt for the gesture and the overlay trigger, and GlobalPopup.kt
or a port of CenteredOverlay.kt for the action dialog.

## Markers, ported 2026-12-06

Web's marker feature (`docs/editor.md`, Markers) now exists on Android, one
file per file where the shape allowed it.

- `editor/marker_state.kt` — `TextMarker`, `SelectionSegment`,
  `selectionSegments`, `hasSelection`, `copyText`, `badgesInBlock`,
  `highlightInBlock`, `overlayForBlock`, `shiftMarkerOnEdit`,
  `shiftMarkersForBlock`. Port of `bbox_drag_reorder_container/marker_state.rs`.
  Kotlin strings are UTF-16 already, so the Rust file's `utf16_slice` and
  `utf16_len` collapse into `substring` and `.length`.
- `editor/PageSession.kt` owns `marker1` and `marker2` as Compose state,
  next to `rows`. They are session only: not in yrs, not sent to the server,
  gone when the page closes. `setMarker` and `clearMarkers` are the writes.
  `onInput` shifts both markers through `shiftMarkersForBlock` before it
  diffs, which is the seam web uses (`on_input` wrapper, before the app sees
  the event).
- `PageSession.deleteBlockById` is web's `db::ui_ops::delete_block`: queue the
  delete and drop the row, nothing else. `onDeleteBlock` (the user action) now
  calls it and keeps its guard, ghost and caret request on top. The marker
  action uses the bare form for the blocks strictly between the two markers.
- `MainPages/ViewPage/main_for_marker_actions.kt` — copy, cut, delete. Port of
  `main_for_marker_actions.rs`. Text edits go through `PageSession.onInput`,
  the same path every other edit takes, so nothing writes into an editor.
- `MainPages/special_menu/MarkerCmp.kt` — the marker widget and the marker
  menu page. `core.kt` renders the "marker" keyword as this widget instead of a
  plain row, the way web's `KEYWORD_PICKER` renders that one entry as its own
  component. `MarkerMenuHandles` in `internally_shared.kt` is web's struct.
- `markdown_conversion/cm.kt` — `MarkerOverlay`, `Cm.setMarkers`. The bundle in
  `assets/` already carried `cmBridge.setMarkers` and the badge/highlight CSS;
  Android had simply never called it.
- `EditableBlock` pushes the overlay from one Effect that skips an identical
  push. The overlay is derived from the whole block list, which changes on
  every keystroke, so without that guard every block would get an empty push
  per character typed anywhere on the page. Same reason web guards its Effect.

Two Android differences:

Where a marker goes. Web copies its `last_edit` (block id plus last reported
caret) because its menu's text field takes focus and its editors only report
while focused. Android has no `last_edit`: `ViewPage.caretForMarker` reads the
caret live with `Cm.getSelection` on the block `focusedBlockId` names, the same
read `insertWikilinkAtCursor` already makes. A CodeMirror keeps its selection
across a blur, so the answer is still right after the menu opens. The lab's
`lastFocusedId` half of that idea survives as `focusedBlockId`; its caret half
does not, because in the lab the Compose text field owned the text.

The clipboard. Android's `ClipboardManager.setPrimaryClip` is synchronous and
never refuses, so there is no failure branch and nothing to await. The popup
still goes up, once, after the write, matching web's "only report once it
worked".

Tests: `android_e2e/tester/tests/test_004_markers.py`. The web suite clicks the
menu's buttons and counts `.cm-marker-badge-1` in the page; Android has no DOM
to look at from the tester, so the same questions go over the debug bus.
`place_marker`, `clear_markers`, `marker_action`, `marker_state`,
`marker_decorations` and `clipboard_text` call the same functions the buttons
call, and `marker_decorations` uses `cmBridge.markerDecorationCounts`, a
read-only hook added to `markdown_js/src/editor.js` for exactly this. It is the
one shared-bundle change; web's own suite reads the class names directly and
does not need it.
