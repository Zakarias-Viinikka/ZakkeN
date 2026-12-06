# Android special menu

Written 2026-11-29. The last check against the code was this session.
Re-checked 2026-12-01: the title search is FTS5-backed now (parity with web's
`search.rs` landed 2026-11-25), so any claim below that Android does not use
FTS5 is stale. `Reads.searchPageTitles` uses `DbManager.searchFts5` for
queries of three characters or more and a substring fallback below that.

Re-checked 2026-12-06: the marker spike was ported to the web client, not to
Android. Web's version is described in `docs/editor.md` under Markers, and
none of this file's marker notes were re-checked against Android code, since
nothing changed there.

Partly shipped. Double-tap on a block opens an overlay, the keyword
field accepts "link to existing page", the title picker searches page
titles, and picking one inserts a wikilink at the cursor. That much is
wired into ViewPage.kt and lives in
android_app/app/src/main/java/z/zndroid/MainPages/special_menu/.

What is not shipped:

- New page. MenuOption.MakeNewPageAndLinkToIt renders a "todo" line.
  Web has the same stub.
- The marker spike. Two markers placed at cursor positions, selection
  highlighted across blocks, and copy / cut / delete over that span. It
  was built in the old lab and ported to web on 2026-12-06
  (`docs/editor.md`, Markers) but not to Android; core.kt still says so
  in its own comment.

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