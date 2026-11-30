# The block editor

Written 2026-11-29 from the docs it replaces. The last real check was
2026-11-25. Treat it as possibly stale.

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
  slice directly is the same. Constants, order of operations and
  release/velocity semantics are unchanged. The interval borrows the
  truth, runs step, releases the borrow, and calls write_back only if
  step reported work, so an idle tick does nothing.

  sync_from_props keeps its three-way split (fast_add / fast_delete /
  full_rebuild) reading truth instead of a signal. Survivors keep their
  internal id (from id_map), their Block wholesale (content ArcRwSignal
  identity, h, measured, y, phase), and therefore their BoxHandle and
  For key, so node_ref and focus survive a rebuild.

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
script. Editing the JS without rebuilding changes nothing.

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

- complex_state/caret/caret_request.rs - the one pending caret request,
  plex pattern.
- complex_state/caret/caret_handlers_registry.rs - block_id to handler,
  registered by each MarkdownConversion once its editor is ready.
- complex_state/caret/focus.rs - the caller pov: focus::at_end,
  at_start, at_pos(block_id, utf16_pos).
- leptos_components/main_content/caret_owner.rs - CaretOwner, the one
  place that places carets. Next animation frame, retries At(pos) beyond
  the text, clamps on the last try.

In: focus::at_* sets the request, CaretOwner calls the block's handler,
the handler calls cm::set_selection and cm::focus_keep_caret.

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

CodeMirror changes event, cm.rs applies the changes to content, then
on_input(BlockInputEvent { block_id, old_text, new_text, was_enter,
cursor_pos }). callbacks/on_block_input.rs does
text_diff::diff_logic::get_diff, batcher_handle::push_edit and updates
page.blocks. The blocks signal flows back down through sync_from_props
into the content signals and the editor follows.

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

Ctrl+E toggles it. Closing with Ctrl+E puts the caret back with
focus::at_pos(last_edit...). Picking a page closes the menu and calls
main_for_inserting_link_to_existing_page_at_position(open,
last_edit.block_id, last_edit.position_last_selected, picked.page_id).
That shows a popup if the block id is empty (click into a block first)
or no open page holds the block; otherwise it inserts the link and puts
the caret right after it.

## Links

Syntax is [[command|rest]]. The parser requires the |, the command may
not contain ], | or a newline, and rest may be anything but a newline.

A click calls main_on_link_click(command, rest) in
main_for_on_link_click/core.rs, which looks the command up in COMMANDS:
Install x, Install y, Install c and Install all things (dummies that
log), and PageNav (rest is a page id, navigates to /MainContent/{id}).
An unknown command logs an error.

The menu inserts [[PageNav|page_id]]. decorations.js WikiLinkWidget
shows the COMMAND as the visible text and ignores the titles map, so an
inserted link displays as the word PageNav.

Known mismatch: wikilink_complete.js, the autocomplete after [[, still
inserts the old [[title|id]] form. That displays the title, but clicking
it fails with an unknown-command error because the title is read as the
command. Not fixed.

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
