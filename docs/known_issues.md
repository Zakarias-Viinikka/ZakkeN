# Known issues

Written 2026-11-29, apart from the offset mismatch entry, which was
rewritten on 2026-11-30. All of these are unfixed on purpose or by
neglect except where an entry says otherwise. Apart from that one entry,
nothing here has been re-verified since the date it was written.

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
   different length.
2. The Delete combine position semantics are wrong.
3. Text offsets: Insert.position is affected too, not just Delete and
   Replace. Fixed 2026-11-30; see the entry below.
4. First-run server link never starting.
5. Drag / stale page.blocks.
6. apply_blob returning changed = false for non-open pages, so menu
   titles do not refresh.
7. A failed transaction commit leaving the transaction open.
8. A rejected letter permanently blocking the send queue.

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
prefix/suffix differ) instead of calling text_diff.getDiff. Unchanged.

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
