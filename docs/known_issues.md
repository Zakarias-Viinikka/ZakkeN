# Known issues

Written 2026-11-29, apart from the offset mismatch entry, which was
rewritten on 2026-11-30. All of these are unfixed on purpose or by
neglect except where an entry says otherwise. Apart from that one entry,
nothing here has been re-verified since the date it was written.

Since this file was written, three audit entries have been fixed on
request rather than being left for the harness. Their entries below
say so. Two are from the audit (#1 and #2); the third (entering lonewolf
twice) was not on the audit list at all.

The big list is 2026_10_31_cqrs_and_server_audit_findings.md, in this
folder. It is a three-pass audit by a separate AI covering
web_interface/src, the drag black box, yrs, the builder and executor,
zakken_server, text_diff, smart_frac_index, love_letter and
client_table_blueprints. It is kept in full rather than summarised
because the specifics are the value.

## Why the audit list is left alone

Those bugs are deliberately not fixed. They are the material the e2e
harness is meant to catch: if the harness is good, its first run fails
on the user-visible entries. If it does not, either the harness has a
blind spot or the finding was wrong, and both are useful. So the
standing instruction is to write e2e tests for the visible entries and
let them fail until the bugs get fixed on their own schedule.

The audit's own priority order, which todo.md repeats:

1. get_diff loses text when a selection is replaced by text of a
   different length. Fixed 2026-11-30; see the entry below.
2. The drag black box's per-frame cost. Fixed 2026-11-30; see the
   entry below.
3. Text offsets: Insert.position is affected too, not just Delete and
   Replace. Fixed 2026-11-30; see the entry below.
4. First-run server link never starting.
5. Drag / stale page.blocks.
6. apply_blob returning changed = false for non-open pages, so menu
   titles do not refresh.
7. A failed transaction commit leaving the transaction open.
8. A rejected letter permanently blocking the send queue.

Item 5 is a different bug from item 2 despite both being about the
black box. Item 2 was how expensive it was; item 5 is that dragging
never writes the new order back to `page.blocks`.

## get_diff dropping text on a length-changing selection replace, fixed 2026-11-30

`text_diff/src/diff_logic.rs::get_diff` decided whether a change was an
Insert or a Delete by comparing the total length of old vs new. When
you replaced a selection with shorter text (select `il` in `Milk`, type
`X`) the string got shorter, so it took the Delete branch and emitted
only `Delete("il", 1)`; the `X` never reached yrs and a reload showed
`Mk`. The reverse case (select `X`, type `YY`) emitted only
`Insert("YY", 2)` and left the `X` in place.

Fixed by computing both middles — the unchanged-prefix length and
unchanged-suffix length are both known — and emitting `Insert` when
only the old middle is empty, `Delete` when only the new middle is
empty, and `Replace` when both are non-empty. The downstream path
already handled `Replace` with unequal halves: `apply_the_text_edit`
removes `old_text` and inserts `new_text` at the byte position.

Covered by `tests/test_004_text_sync.py::test_replacing_a_selection_with_shorter_text_keeps_the_typed_text`
and by unit tests in `diff_logic.rs` for both directions and for pure
middle Insert/Delete.

## The drag black box's per-frame cost, fixed 2026-11-30

The audit's item 2. The black box held every block in one
`RwSignal<Vec<Block>>`, and Leptos cannot lend a borrow out of a signal,
so every read cloned the whole vector. Four sources of cost; the first
two were the audit's, the other two were not:

1. The 16 ms interval cloned the vector every tick whether or not
   anything moved.
2. `cascade::step` cloned again unconditionally with `blocks.to_vec()`.
3. Every rendered box built five closures that each did a tracked read
   plus a linear scan by id, so one `boxes.set` re-ran 5N closures and
   did ~3N² comparisons per frame.
4. The outer `For` took `each=move || boxes.get()`, so the keyed diff
   walked a fresh clone and the stage's `style:height` re-ran too.

Fixed by changing the granularity, not the constants. The physics
truth is now a plain `Vec<Block>` inside a component-local
`BoxStore` (Arc/Mutex only so the store can be `Send` — wasm is
single-threaded, the mutex is uncontended). The view iterates a
signal of block internal ids; each box's handle (one per block,
holding that box's own `ArcRwSignal`s) is looked up from the store
on mount. `cascade::step` returns only a `bool`;
the `to_vec` snapshots are gone because reads and writes were already
phased. `write_back.rs` is the one function that writes truth into the
signals, diffing per field and skipping the dragged box, and the
interval only calls it when `step` reports work. `sync_from_props`'s
three-way fast-add / fast-delete / full-rebuild split is unchanged,
and internal ids survive a rebuild via `id_map`, so a block that
survives keeps its `node_ref`, its focus and its scroll position.

Detail and file map in `docs/editor.md`. Tests: `test_009_block_editing.py`
in `complete_e2e/`.

Known debt left in place. `BoxStore::borrow` and `BoxStore::borrow_mut`
both take the same mutex and return the same exclusive guard; the two
names are RefCell-flavoured and imply a shared/exclusive split that
isn't there. Cosmetic; every caller already treats both as a lock.

`is_title` is captured once on the child's mount. If a survivor's
`is_title` ever flipped during a `full_rebuild`, that child would go
stale. Not reachable today: the audit records that `is_title` is
computed at creation and never reconciled (there is no `UpdateIsTitle`
op), so it cannot flip on a survivor. If that op is ever added, this
note becomes live.

## The offset mismatch, fixed 2026-11-30

The textarea counts UTF-16, text_diff counts chars, and yrs counts
bytes. A love letter carries characters throughout; edit_block_text
turns the character position and character length from the letter into
the byte position and byte length yrs reads, so the edit lands on the
character the letter meant even when å, ä, ö or an emoji sits before it.
That covers Insert as well as Delete and Replace. A range past the end
returns a YrsError instead of panicking inside yrs, which on wasm used
to kill the instance. Tests in yrs/tests/unicode_edit_tests.rs.

ops.unicode_edit in
android_app/app/src/main/java/z/zndroid/Tests/OpsChecks.kt is still out
of DevCheckRegistry.checks. Re-add it and run the Android suite to
confirm on device.

Android still computes its own diff (computeDiff, a code-point
prefix/suffix differ) instead of calling text_diff.getDiff. That
workaround was in place because of the get_diff bug above; with the
bug fixed 2026-11-30 the workaround is removable. Removing it is the
entry in todo.md, not done yet.

Caveat for whoever does it: the get_diff fix was verified on web only
(test_004 in complete_e2e). computeDiff and get_diff should agree, but
that is read from the code, not measured on Android. Run the Android
suite after the swap.

## Entering lonewolf twice downgraded the state, fixed 2026-11-30

`db/dev_actions.rs::enter_lone_wolf` had its own copy of the
"state after entering lonewolf" rule:

    ConnState::Connected => Lonewolf,
    _ => LonewolfAndOffline,

while `owner_of_interacting_with_server/drift/enter_lonewolf.rs` had:

    Connected | Lonewolf | LoggingIn => Lonewolf,
    _ => LonewolfAndOffline,

So entering lonewolf a second time while already `Lonewolf` fell into
the `_` arm and flipped to `LonewolfAndOffline`. The dev-panel button
and the e2e test event both went through `db/dev_actions`; the drift
popup path went through the drift module.

Fixed by extracting the rule into `state_after_entering_lonewolf` in
the drift module, re-exporting it through
`owner_of_interacting_with_server`, and having both call sites use it.
Tests: `tests/test_007_drift/test_enter_lonewolf.py` in `complete_e2e/`.
The comment on the extracted function says why `Lonewolf` must be in
the first arm: entering twice has to be a no-op, not a downgrade.

## Two tabs and pages that get pulled

Two tabs with the same page open is not supported. A deliberate check
with a message ("edits are not working right now, the app does not
support two tabs having the same page open") is not built.

A client pulling pages - import, or GetAllYrsPages - is not necessarily
registered to receive love letters yet. If someone else's edit lands
mid-fetch, the client may get neither the new page state (it already
fetched that page) nor the letter. The idea is to make the client ready
to receive letters before it starts pulling. The open question is when
the server starts rowing letters for a client: at login, or only after
the first full sync. Pausing other requests during pagination was
considered and rejected, because the edit comes from another client and
the server would have to block everyone.

## Sync edge cases recorded but not fixed

Adopt racing with concurrent edits. Adopt replaces the server's dataset
with the caller's, and a queued edit can be acked and then wiped by an
adopt that runs after it. The reverse ordering is safe, because the
letter hits the drift check and is refused. The fix is on the client
side, not the server's, and it only matters once adopt exists.
Written down so the adopt plan accounts for it.

A client that was offline when its dataset was replaced learns at its
next login, not before. That is by design; the client may get neither
half of an edit - the new page state or the letter - if the edit lands
mid-fetch, which is the pagination case above.

## Web client gaps

The back button does not re-render without a manual refresh. Cause not
diagnosed.

The wiki-link autocomplete still inserts the old [[title|id]] form, so
an autocompleted link displays the title but clicking it fails with an
unknown-command error. Details in editor.md.

Unit tests for keys.rs and edit.rs were never run. Holding Delete on an
empty block logs "delete block failed, found no block with id"; best
guess is key repeats reaching the editor before the caret moves, so the
same block is asked to delete repeatedly. Harmless.

Shift+Enter was never compared against the old behaviour.

The special menu is unstyled against the dark theme, and its NewPage
option is still a todo.

## Server gaps

The server never prunes anything. love_letters_from_clients keeps every
letter forever, unsent rows are queued for every registered user
including abandoned test names, and the client's seen_server_letters
grows forever. Each notify makes the server re-push the user's whole
unacked backlog, so a burst of N letters can push each letter up to N
times. get_unsent_letter_ids_for_user has no ORDER BY although a comment
claims oldest-first.

Identity is "same name = same user" with no auth. A second device using
the same name takes over the first one's socket. Fine on a local
network, not a design that survives anything wider. Note that the audit
found the code refuses a duplicate register instead, so docs and code
disagree here.

The server has no keepalive, so half-open connections look live to the
telephone until a send fails. At-least-once delivery covers the data,
but notify_all keeps counting them as reached.

Server migrations are not built. schema/migration/ is empty on purpose;
every table is created by create_table_if_not_exist on startup, and
that returns early when the table already exists. This has bitten: on
2026-11-30 tbl_pages renamed pages.page_status (BLOB) to
page_is_disabled (TEXT). The web client has a migration for it
(web_migrations/schemas/version3.rs). A server db created before the
change keeps the BLOB column and nothing rewrites it, so the server
reads text from a column that still holds yrs blobs. Recreating the
server db or writing a server-side migration are the two ways out.

## What is not built at all

Export, import and adopt. Reconcile is built end to end; wipe exists
server side. The automatic wipe on
drift_solution = WipeSelfAndAdoptServer at login is not built, and
neither is the picker for drift_solution = None.

Cache and preload is designed and not built. Backlinks are still a
planned on-demand query rather than a table, and the CRDT backlinks
table was removed on 2026-11-25.

The Android AI Lab is not mounted, and the Android send path,
two-client visibility, drift/reconcile and wipe are unverified.

## Cross-client Android e2e harness, state as of 2026-12-01

The new suite in e2e_android_tests/tester/ passes its first five tests:
orchestrator plumbing, the app lifecycle, receiving three seeded pages,
picking up pages created after it connected, and surviving a wipe with a
reset and re-register. The rest are written against a debug command bus
that does not exist in the app yet, so they skip with a clear reason.
Detail and the contract they need is in
android_app/docs/nov30_detailed_instructions_on_how_to_continue_work.md.

Two things the suite already established:

Pushing pages to an Android client that is already connected and empty
works. The "start over fresh" bug todo.md lists did not reproduce.

The app cannot reach the harness without a debug-only broadcast receiver:
there is one lonewolf receiver, logcat only, and no way to read the
connection state back out.
