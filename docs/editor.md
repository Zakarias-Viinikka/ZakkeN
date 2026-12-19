# The block editor

Written 2026-11-29 from the docs it replaces. The last real check was
2026-11-25. Treat it as possibly stale. Touched 2026-12-01 to point at
`docs/typing_corruption.md` from the typing-flow section and to note the
Android copy of the CM6 bundle, and again to record that the typing flow is
fixed and mirrored on Android. Markers section added 2026-12-06 after the
two-marker selection was built for web.

Everything here is under
cqrs_state_synchronization/web_interface/, relative to that root unless
a path is absolute.

bbox_drag_reorder_container/drag_reorder_black_box/ and
markdown_conversion/ are bbox code: the human has not reviewed their
internals. If a feature needs changing inside them, say so first.
Refactoring them is not a cost, keeping them maintainable is.

lib.rs and mod.rs hold only pub mod, pub use and use lines.

## The container

src/bbox_drag_reorder_container/:

- drag_reorder_container.rs - DragReorderContainer, the wrapper the app
  calls. It builds render_block (which renders MyBlockContent per
  block), renders DragReorderBlackBox, hosts the special menu, and owns
  the Ctrl+E listener. Props: pages, blocks, on_move, on_block_input,
  on_delete_request, on_merge_with_above, on_split, on_navigate. It also
  does expect_context::<OpenPages>().
- my_block_content.rs - a thin adapter from BlockRenderInput to
  MarkdownConversion. It also builds LastEditInfo from the editor's
  caret events and writes the container's last_edit signal.
- shared_internally.rs - LastEditInfo { block_id,
  position_last_selected }. The default (empty id, position 0) means
  nothing has been touched yet.
- main_for_inserting_link_to_existing_page.rs.
- drag_reorder_black_box/ - the drag machinery. Blocks are absolutely
  positioned boxes owned by rapier2d, not normal flow, and a
  ResizeObserver reports each box's height. The title block has no drag
  handle. Callers get a renderer-for-blocks prop so they never touch the
  inside.

  State shape (checked against the code 2026-11-30): the physics truth is
  a plain Vec<Block>, not a signal. box_store.rs owns it inside a
  BoxStore (Arc<Mutex<Inner>>, the Arc/Mutex only so the store can be
  captured by For's children closure and by the stage's mouseleave
  handler; wasm is single-threaded, the mutex is uncontended). Inner
  also holds the per-block handle registry and the block-id -> internal-id
  map and next_id, both demoted from signals. black_box_state.rs bundles
  the store with the remaining signals - ids (block internal ids in
  truth-vec order, which the view iterates; each child looks its own
  handle up through BoxStore::get_handle), stage_height, page_count,
  current_page_ids, stored, drag, rect_drag - and the rapier world, and
  is what sync, mouse, apply_move, heights, write_back and the interval
  all take.

  Per-box signals live in a BoxHandle (box_handle.rs): block_id,
  content ArcRwSignal, and ArcRwSignals for x, y, ghost, measured,
  is_title, dragging. Everything else (target_y, vel, phase, h, prev)
  stays on the truth Block and is never rendered. Every field is
  ArcRwSignal, not RwSignal, and that is load-bearing: `write_back`
  creates handles inside the `sync_from_props` Effect, so a plain
  RwSignal would be owned by that effect and disposed the next time it
  re-runs (any add/remove/reorder). The next `handle.x.get_untracked()`
  then panics with "reactive value ... has already been disposed."
  ArcRwSignal is tied only to its Arc count, so it survives.

  write_back.rs is the one function that writes truth into the signals:
  it diffs per field, writes only what changed, skips x/y for the
  currently-dragged block, and compares ids / stage_height before
  setting them. Every caller - the interval after step, sync's finish,
  apply_move, apply_heights, the vacuum path in mouse-up - goes through
  it. clear_drag_visuals in the same file restores the dragged handle's
  position from truth and nulls drag and rect_drag; it's called from
  mouse-up, the stage's mouseleave, and finish_sync.

  cascade::step and release_pass no longer clone a snapshot; reads and
  writes are phased (collect releases, then apply), so iterating the
  slice directly is the same. Order of operations and release/velocity
  semantics are unchanged.

  TRIGGER is a literal 13.0, not `GAP - CONTACT`. Deriving it from the
  block gap meant it moved whenever the gap did: GAP was 16, so the
  trigger was 13; tightening the gap to 2 on 2026-10-27 made it -1, and
  `gap.abs() >= TRIGGER` can never be false for a finite gap, so every
  waiting block released on the next tick. The ripple was gone from that
  date until 2026-11-30 and nothing in cascade.rs had changed to show it.
  A distance in pixels must not be derived from a different distance in
  pixels. The interval borrows the
  truth, runs step, releases the borrow, and calls write_back only if
  step reported work, so an idle tick does nothing.

  sync_from_props keeps its three-way split (fast_add / fast_delete /
  full_rebuild) reading truth instead of a signal. Survivors keep their
  internal id (from id_map), their content ArcRwSignal identity, h and
  measured, and therefore their BoxHandle and For key, so node_ref and
  focus survive a rebuild. They do NOT keep y, vel or phase wholesale:
  commit is called with every surviving internal id as a snap id, so a
  full_rebuild snaps all of them to their new target and Idle. Only
  fast_add and fast_delete animate.

  fast_add and full_rebuild insert into id_map; fast_delete removes the
  entry along with the block. It did not before 2026-11-30, and the hole
  was real: a block deleted and re-added in one flush kept its old
  internal id, so `ids` was unchanged, the mounted child held the handle
  write_back had just pruned plus its old content signal, and the editor
  went dead.

  Each page's collider in rapier is one fixed body spanning that page's
  column, and `page_order` counts a block as on the page only if the
  block's top edge falls inside it. Its height used to be a flat 20000
  in rebuild.rs, which silently lost every block below y around 20024,
  roughly 350 blocks. Lost blocks drop out of `page_order`, so
  `current_arrangement` comes back short, every props update looks
  structural, every keystroke forces a full_rebuild (which also calls
  clear_drag_visuals), and `commit` in apply_heights and apply_move
  never sees them. The height is now derived from `stage_height`, so the
  band always covers the content. Fixed bodies, nothing simulated, so a
  taller collider costs nothing.

  Two conditions are treated as impossible and reported rather than
  handled: a `page_order` id with no block in the store, and a fast_add
  for a block id the store already holds. The first substitutes an empty
  string, which still reads as a difference and forces the rebuild; the
  second falls back to full_rebuild. Both log to the console every time
  and raise one error popup per page load, because sync_from_props runs
  on every keystroke and the failure is otherwise invisible: the page
  looks fine, a drag just stops working.

  Page panels are positioned by `style:left`, which reads
  `current_page_ids` tracked. It used to read it untracked inside the
  keyed `For` child, so the string was fixed at mount and a panel stayed
  in its old column while the blocks and rapier regions moved.

  Relevant files: drag_reorder_black_box.rs, black_box_state.rs,
  box_handle.rs, box_store.rs, write_back.rs, rapier_world.rs, layout.rs,
  mouse.rs, sync.rs (sync_from_props), heights.rs, cascade.rs,
  drag_state.rs, apply_move.rs, rebuild.rs, types.rs and the CSS.

BlockRenderInput { block_id, content: ArcRwSignal<String>, ghost,
is_title }. MoveEvent { moved_block_id, from_page_id, to_page_id, above,
below }. There is no separate pure_web_ui_components crate; it was tried
and folded back in.

## The markdown editor

The CodeMirror 6 editor replaced the textarea in every block and works.

src/markdown_conversion/:

- markdown_conversion.rs - MarkdownConversion, one editor for ONE block.
  content: ArcRwSignal<String> is the single source of truth: typing is
  applied to it, and outside changes to it are pushed into the editor
  with a minimal diff, caret kept, no echo. Props include on_input,
  on_delete_request, on_merge_with_above, on_split, on_navigate,
  is_title, ghost, placeholder, on_link_click, on_caret_moved, titles
  and class.
- cm.rs - the ONLY file that talks to JS. JS-to-Rust events arrive as a
  window CustomEvent named cm with a JSON detail, parsed into CmEvent
  (Changes, Key, LinkClick, Selection). CmEditor is the component.
- keys.rs - pure key decisions (decide). Only ArrowUp, ArrowDown, Enter,
  Backspace and Delete are reported. Also holds split_utf16.
- edit.rs - Change and apply_changes.
- main_for_on_link_click/ - click handling for [[command|rest]] links.

markdown_js/ is node source: package.json plus src/{editor,decorations,
link_parser,theme,wikilink_complete}.js. editor.js is a CodeMirror
wrapper with no app logic. Building it is ./rebuild_markdown.sh in
web_interface/ (it runs npm run build, esbuild, iife) and writes
markdown_web_output/cm_bridge.js, which index.html loads as a classic
script. Editing the JS without rebuilding changes nothing. Android keeps
a copy of that build output and `android_app/update.sh` refreshes it.

editor.js also carries test-driving hooks for the Android e2e suite
(`userType`, `userKey`, `userClear`, `hasFocus`) plus a return value from
`setText` used by temporary logging. They are described in
android_app/docs/E2E_ACTION_SYSTEM.md. A change to how user input is
handled has to keep them working, or the Android tests drive a path no
user takes.

theme.js is a transparent dark theme that inherits font, size and colour
from .ps-content, so the title size works. It sets .cm-scroller overflow
visible, which fixes a stray scrollbar on the title. The focus rule in
drag_reorder_black_box.css is .ps-content:focus-within.

## Offsets

All caret offsets are UTF-16 code units: CodeMirror, CaretPlace::At and
keys::split_utf16 all use them. Rust byte or char offsets must never be
used for caret positions. yrs uses bytes, and text_diff counts chars,
which is the bug behind the Swedish-letter case in known_issues.md.

## Caret

- complex_state/page_input_queue/focus.rs - the caller pov: focus::at_end,
  at_start, at_pos(block_id, utf16_pos), stay(). It pushes a caret
  destination through the page input queue's caller handle.
- page_input_executor/place_caret_in_block_once_its_editor_is_ready.rs -
  the one place carets are placed: wait for the block's EditorHandle with
  a 2 s timeout, reconcile, clamp, set_selection, focus_keep_caret,
  verify focus for up to 5 frames.
- complex_state/page_input_queue/editor_handle.rs - EditorHandle, how the
  executor talks to one editor. editor_handles_registry.rs maps block id
  to handle with a token, and has the async wait used when a block's
  editor has not mounted yet.
- markdown_js/src/input_capture.js - window-level capture-phase keydown
  and pointerdown, active only after setInputCaptureEnabled(true).
  Swallows whitelisted keys and emits "cm_input".
- markdown_conversion/main_for_turning_raw_browser_input_into_queued_page_input.rs
  - the builder: registers the cm_input listener once and turns capture on.

In: focus::at_* pushes a caret destination; the executor applies it as the
reply to the item in flight, before anything queued behind it.
CaretOwner is gone. There is exactly one mechanism that places a caret.

Out: editor.js emits selection {head} when the selection changed, the
doc changed or focus changed, and the view has focus. Then CmEvent,
then on_caret_moved, then MyBlockContent builds LastEditInfo and writes
the container's last_edit. MarkdownConversion never sees LastEditInfo.
Because editors only report while focused, last_edit stays frozen while
another surface has focus, which is why the menu needs no snapshot.

## Programmatic edits

The pattern to copy (main_for_inserting_link_to_existing_page.rs and
callbacks/on_split.rs): find the page with
open.page_and_boss_for_block, compute the new text, get_diff, push_edit,
update page.blocks, then focus::at_pos. Never write into the editor
directly.

## Typing flow

The flow below works for slow and fast input since 2026-12-01; before that
it corrupted the text under fast input on both clients. See
`docs/typing_corruption.md` for the evidence and what was fixed. The rule it
came out of: a block's text has one owner, `content`, and the caret and the
newly-created block are state the next keystroke must not outrun, which is
what the queue is for. Android mirrors the same flow in
`complex_state/page_input_queue/` and `page_input_executor/`.

User input is captured at the window in the capture phase by
markdown_js/src/input_capture.js, which swallows whitelisted keys and
emits "cm_input". cm.rs parses that into RawInput;
main_for_turning_raw_browser_input_into_queued_page_input.rs turns each
into a QueuedInput; the page input queue's owner orders them; and
page_input_executor/ applies each one only when its target block's editor
is ready. CodeMirror holds the text and content is its mirror.

CodeMirror changes event, cm.rs applies the changes to content, then
on_input(BlockInputEvent { block_id, old_text, new_text, was_enter,
cursor_pos }). callbacks/on_block_input.rs does
text_diff::diff_logic::get_diff, batcher_handle::push_edit and updates
page.blocks. The blocks signal flows back down through sync_from_props
into the content signals; a content change that differs from what the
editor last reported makes MarkdownConversion's Effect push a reconcile
item, and the executor applies the one-way reconcile rule. Nothing else
pushes Rust text into an editor.

## Editing is locked while an incoming letter is merged

`complex_state/editing_lock.rs` is one global bool. Every
MarkdownConversion reads it and calls `cm::set_editable` when it changes;
the merge path in
`owner_of_interacting_with_server/main_for_applying_love_letter_from_server_to_app.rs`
sets it true around its work and false afterwards, error path included.

Why it exists. `build_merge_blob` merges the incoming snapshot into the
open page's yrs doc *in place*, before anything is written to the db. If
the db write then fails, the doc holds a merge the db does not have. The
recovery is to drop that doc (set `boss_of_yrs` to `None`) so the next
read rebuilds it from `pages.blobbed_page`, which is the state that is
actually stored. That rebuild replaces `page.blocks`, and it cannot run
under a keystroke: typing writes `page.blocks` synchronously, so a
rebuild would drop the character, and the diff already queued for it
would then apply to text it was not computed for.

The db write lock does not cover this and is not a substitute. Typing
never takes it; only the flush to the db does. So the write lock says
nothing about whether the UI is mid-edit.

What the lock does not stop: navigating, dragging, and the special menu.
Only typing. The rebuild touches `page.blocks` and the doc, and none of
those actions write to either one mid-merge.

The ghost rule and the lock are one condition, not two. A block being
dragged away is a ghost and must not take input; a locked page must not
either. Both live in a single Effect in `markdown_conversion.rs`, because
two Effects would each call `set_editable` and the last to run would win
regardless of the other.

On failure the page's rows are deliberately left alone. They describe the
db, which is the correct state, and the doc is rebuilt the next time
anything reads the page. The user sees a one-shot error popup saying the
edit was dropped from this window and the server still has it. Their own
typing is safe without any extra step, because the batcher is flushed
before the merge runs.

## Keys

Enter in a non-empty non-title block splits at the cursor through
on_split, carrying (block_id, text_before_cursor, text_after_cursor).
Enter in an empty block or the title behaves as before. Shift+Enter also
splits; there is no distinct shift path. The three-newlines rule and
check_if_should_make_new_block are gone.

The split makes the new block id in the UI (new_local_block_id, 32
random hex characters), queues the old block's trim and the new block's
add, updates page.blocks in one go with the new row right after the old,
and sets focus at the start of the new block.

Backspace or Delete in an empty non-title block asks MainContent to
delete the block, refused when there is only one normal block left.
Backspace at position 0 of a non-empty non-title block merges into the
block above, cursor at the join point.

Arrow keys: Down at the very end of a block focuses the start of the
block below; Up at the very start focuses the end of the block above.
Anything else is left to the browser. Shift, Ctrl, Alt or Cmd skips
this so selection still works. Goes through on_navigate and the
FOCUS_BLOCK_ID / FOCUS_BLOCK_AT_START signals.

## Special menu

src/leptos_components/special_menu/: core.rs (SpecialMenu, the WriteField
keyword picker, and NewPage, still a todo), internally_shared.rs
(TitleMatch { title, page_id }, MenuOption), and cmp/link_to_other.rs
(LinkToExistingPageComp, which searches titles through
db::reads_wrapper::search::search_page_titles, fts5).

Ctrl+E toggles it. Whether it is open is a global plex flag,
`complex_state/special_menu_is_open.rs` (`plexget_special_menu_is_open`,
`plexset_special_menu_is_open`, `close_special_menu`). The container's Ctrl+E
listener reads it, opens or closes it, and closes it whenever a menu action
runs (marker place/clear/copy/cut/delete/group, link, delete group, new
page), and on container disposal. The components under
`leptos_components/special_menu/` do not touch the flag themselves; after
2026-12-19 an action in the keyword list may render its own buttons but the
closing is still done by the callbacks the container passes in. Closing with
Ctrl+E puts the caret back with focus::at_pos(last_edit...). Picking a page closes the menu and calls
main_for_inserting_link_to_existing_page_at_position(open,
last_edit.block_id, last_edit.position_last_selected, picked.page_id).
That shows a popup if the block id is empty (click into a block first)
or no open page holds the block; otherwise it inserts the link and puts
the caret right after it.

## Markers

Also on Android since 2026-12-06, one file per file where the shape allowed
it; see `docs/android_special_menu.md`, "Markers, ported". The two Android
differences are how a marker learns its caret (a live `Cm.getSelection` read
instead of a `last_edit` copy) and the clipboard (synchronous, so no refusal
branch).

Two markers, each a position inside one block. The state is owned by
`DragReorderContainer`, next to `last_edit`, and lives in
`bbox_drag_reorder_container/marker_state.rs`: `TextMarker`, `MarkerState`,
`selection_segments`, `has_selection`, `copy_text`, `shift_marker_on_edit`,
`shift_markers_for_block`. Both are plain `RwSignal`s and session only —
not in yrs, not sent to the server, gone on reload. A marker whose block is
deleted drops out of the selection instead of pointing at a stale spot.

A marker is a position, not a selection. The selection is whatever lies
between the two in page (cascade) order, which is what lets it span blocks:
every block is its own CodeMirror with its own document, and a CodeMirror
selection cannot reach outside one. Positions are UTF-16 code units, like
every other caret offset here.

Rust owns the positions; the editor only draws them. A keystroke shifts a
marker in Rust (`shift_marker_on_edit`, the common prefix/suffix rule, run
from the container's `on_input` wrapper before the app sees the event), and
the new overlay is pushed down. Mapping in the editor as well would leave
two opinions about where a marker went, which is how a badge ends up one
character off.

Drawing goes through the same decoration layer as markdown and wiki links:
`markerStateField` in `markdown_js/src/decorations.js`, fed by
`cmBridge.setMarkers(id, {positions, highlight})` from `cm::set_markers`.
`MarkdownConversion` takes one optional prop, `marker_overlay:
Option<Signal<MarkerOverlay>>`, and pushes it from an Effect that skips an
identical push — the overlay is derived from the whole block list, which
changes on every keystroke, so without that guard every block would get an
empty push per character typed anywhere on the page.

The menu is one piece. `MarkerWidget` is the `KEYWORD_PICKER` entry for
"marker", rendered as a widget inside the keyword list instead of a button:
row one is Marker 1 / Marker 2 always, row two is Clear once any marker
exists, and once both exist a third row is Copy / Cut / Delete / Group,
disabled while there is no selection — two markers at the same place is not
a selection, and neither is an empty span. There is no second page to open
(until 2026-12-19 there was a "Marker Menu" button leading to a separate
page; it was removed). Picking a marker copies `last_edit` into the signal,
closes the menu and calls `focus::at_pos`, so the user can move to the other
end and place the second one. Every button closes the menu through
`complex_state/special_menu_is_open.rs`'s `close_special_menu()`, which
`drag_reorder_container.rs` hands down through the marker callbacks.

The three actions live in
`bbox_drag_reorder_container/main_for_marker_actions.rs` and edit text the
same way everything else does: `get_diff`, `push_edit`, update
`page.blocks`, with the editor following through the reconcile rule. Blocks
strictly between the two markers are removed with
`db::ui_ops::delete_block`. The title is never an endpoint and is never
deleted. Clipboard writes go through the async Clipboard API: the success
popup goes up only once the promise resolves, and a refused write still lets
a cut proceed, since the text is going either way.

## Links

Syntax is [[command|rest]]. The parser requires the |, the command may
not contain ], | or a newline, and rest may be anything but a newline.

A click calls main_on_link_click(command, rest) in
main_for_on_link_click/core.rs, which looks the command up in COMMANDS:
Install x, Install y, Install c and Install all things (dummies that
log), and PageNav (rest is a page id, navigates to /MainContent/{id}).
An unknown command logs an error.

The menu inserts [[PageNav|page_id]]. decorations.js WikiLinkWidget
shows the target page's title for PageNav links, looked up from the
titles map (empty title or unknown id: falls back to the command word
PageNav). Web's markdown_conversion.rs fills the map: page_ids_in_text
-> get_titles_for_page_ids -> cm::set_titles; Android mirrors it in
EditableBlock.kt (getTitlesForPageIds in Reads.kt, pageIdsInText in
page_nav.kt, Cm.setTitles). Disabled pages are included so their title
still shows.

wikilink_complete.js, the autocomplete after [[: options come from the
titles map Rust supplied, and picking one inserts [[PageNav|id]]
(fixed 2026-12-05).

## Decisions already made

- No plex getter for the caret position. It stays inside the container
  folder and travels by props.
- Passing the RwSignal<LastEditInfo> to every block is fine.
- No Option and no fallback to the first block. An empty or stale block
  id means a popup.
- Editing goes through the global OpenPages from inside the container
  folder, not through a new prop.
- Only the menu's own box blocks clicks to the page behind it; there is
  no full-screen backdrop.

## Open items

- The link display and autocomplete mismatch above.
- NewPage in the special menu is still a todo.
- Menu styling is a plain white background; buttons are unstyled and the
  locked dark-red page is not matched.
- page2 exists in OpenPages but MainContent gives the container only
  page1's blocks.
- Unit tests for keys.rs and edit.rs were never run.
- Holding Delete on an empty block logs delete block failed. Best guess:
  key repeats reach the editor before the caret moves up, so the same
  block is asked to delete repeatedly. Harmless.
- The wiki-link autocomplete popup was not styled for the dark theme.
- Shift+Enter was never compared against the old behaviour.
