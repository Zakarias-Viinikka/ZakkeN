# Known issues

Written 2026-11-29. Entries checked against the code on 2026-11-30 say
so; the rest are unverified since the date the file was written. Checked
again 2026-12-01: the fast-typing entry at the top and the Android e2e
section are current as of that date.

Fixed entries are deleted rather than kept as history. The audit list
and what happened to each of its findings live in
`docs/2026_10_31_cqrs_and_server_audit_findings.md`, and git has the
rest.

The big list is 2026_10_31_cqrs_and_server_audit_findings.md, in this
folder. It is a three-pass audit by a separate AI covering
web_interface/src, the drag black box, yrs, the builder and executor,
zakken_server, text_diff, smart_frac_index, love_letter and
client_table_blueprints. It is kept in full rather than summarised
because the specifics are the value.

## Android still carries workarounds for bugs fixed on the Rust side

These are fixed in Rust. They stay listed because Android can still
reach them by hand.

- `ops.unicode_edit` in
  `android_app/app/src/main/java/z/zndroid/Tests/OpsChecks.kt` is out of
  `DevCheckRegistry.checks`. Re-add it and run the Android suite on a
  device to confirm the non-ASCII fix there. `yrs/tests/unicode_edit_tests.rs`
  covers it on the Rust side.
- `PageSession.computeDiff` is gone (2026-11-30) and `getDiff` is called
  directly, so there is nothing left to swap. Still unverified on a
  device: that typed edits with å/ä/ö or emoji land where intended.
  Re-add `ops.unicode_edit` to `DevCheckRegistry.checks` and run the
  Android suite to confirm.

## Two blocks can share a frac, and that is not being fixed

Two clients splitting the same gap at the same moment both compute
`key_between(above, below)` and, because it is deterministic, both get
the same key. Those two blocks then share a frac.

Harmless. Blocks sharing a frac are ordered between themselves by block
id, which is arbitrary but stable and identical on every client because
the ids live in the document. Inserting between the tied keys does not
fail and does not exhaust the encoding; `key_between` returns the same
key again. The sqlite mirror sorts with `ORDER BY frac_position` and
leaves ties to sqlite, which could in principle order a tied pair
differently from yrs and swap them across a reload — still only visual,
and not checked.

Decided 2026-11-30: not fixing. A rebalance would rewrite every frac on
the page, emit a letter per block, and need all clients to agree, to
replace one arbitrary tiebreak with another. Reasoning and the test that
established it: `docs/2026_10_31_cqrs_and_server_audit_findings.md`,
`smart_frac_index/src/frac_core/main_for_verifying_that_hex_key_order_matches_fracindex_order.rs`.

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

## Fast typing corrupts block text: fixed on web, open on Android

Fixed on web 2026-12-01 by the page input queue: every keystroke and every
caret move goes through one ordered queue, and the executor applies each
item only once its target block's editor is ready. A fast
"hello"+Enter x10 now yields `Grocery list, Milkhello, hello x9, empty,
Eggs, Bread, Butter, Coffee beans`. `test_010_typing_matrix.py` still
fails on its own assertion, which expects ten blocks reading exactly
`hello`; the block list is the thing to judge by. Full write-up:
`docs/typing_corruption.md`.

Android had it for the same reason in a different shape: two owners of the
same block text (the CodeMirror document and a Kotlin shadow) and the shadow
pushed back into CodeMirror while it lagged. Fixed 2026-12-01 by mirroring
web's page input queue, so CodeMirror owns the text on both clients. See
`docs/typing_corruption.md` and `android_app/docs/INVENTED_ON_ANDROID.md`.

Android's job is to mirror web's shape, which is not a translation: web
has a `content` signal plus an explicit caret mechanism, Android has a
Kotlin shadow plus a push whenever the two differ. Mirroring means
reshaping Android's editor path.

## Web client gaps

The back button does not re-render without a manual refresh. Cause not
diagnosed.

The page input queue cannot hold IME composition: the letters land in
whatever is focused, and the queue only learns about the commit afterwards.
Dead keys produce no event at all and stay invisible to it. Undo/redo, paste, cut, select-all and
mouse dragging stay native and can reorder against queued items during a
transition. Also: `complete_e2e`'s `two_browser_stage` now keeps its two
browsers for a whole test file and makes fresh contexts per test. Tests
still share the browser processes, so a crashed renderer affects the rest
of the file.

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

The Android AI Lab is not mounted. The cross-client suite has since
verified receive (pushed pages on a connected client, reset and
re-register). Still unverified: the Android send path (nothing tests
Android → server → web), two-client visibility in that direction, and
drift/reconcile on a device.

## Cross-client Android e2e harness, state as of 2026-12-01

The suite in e2e_android_tests/tester/ passes its first six tests:
orchestrator plumbing, the app lifecycle, receiving three seeded pages,
picking up pages created after it connected, surviving a wipe with a reset
and re-register, and the debug command bus itself. The debug bus now exists
at contract 2 and carries a step runner (`run_steps`) so a test can put two
edits inside one 500 ms batcher window; see
android_app/docs/E2E_ACTION_SYSTEM.md. The two editor tests (`test_007`,
`test_008`) are written and fail on the fast-typing corruption above.

Two things the suite already established:

Pushing pages to an Android client that is already connected and empty
works. The "start over fresh" bug todo.md lists did not reproduce.

The app cannot reach the harness without a debug-only broadcast receiver:
there is one lonewolf receiver, logcat only, and no way to read the
connection state back out.

## 
- **Wipe then reset gives "name already taken".** Small bug, not started.