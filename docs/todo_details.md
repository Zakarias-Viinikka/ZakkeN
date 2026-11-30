# TODO details

Long-form prose for the items `todo.md` lists tersely. One section per item.

## Edits for already-deleted blocks

If a client sends a love letter for a block the server has already seen deleted, the edit currently gets dropped. Instead: hold it, and later surface it to the user as "we synced this edit but its block was gone, want to look?". Way down the line. Not started.

## Automated e2e from the template

The template (`connecting_to_server_template`) has a full state x action grid: every sync mode, connection state and verb combination has a defined behaviour. That grid should become automated tests, not just a manual hand-walk.

Shape: run the server, run the web app, click "Start tests" in the app, and let the tests drive the scenarios. Each row of the state table is a test case. Some assert visible state (border colour, status line, panel readouts), some assert on events (a popup appeared, a mode changed, an error is shown).

Then a shell script on the computer that runs the whole thing headlessly: start `trunk serve`, start the server, launch Playwright, trigger the in-app test runner, wait, read the result, print pass/fail plus what went wrong for each failure.

Not started. Open questions: where the test data lives, how tests reset between cases (reload? a reset endpoint on the fake server?), and what "run the same tests on the real web_interface + zakken_server" looks like.

## Feel-labs port

The cascade crate is `android_app/rapier2d_wrapper/`, with modes Fall, Spring and Ripple in `types.rs`, and the Kotlin side is `cascade/` (CascadeController, CascadeColumn, PageCascade). The lab's theme, popups, nav row, indent animation and delete ghosts all landed.

Left: drag-reorder. Nothing in `cascade/` handles dragging, and the app has no drag handle, so blocks only move by editing.

## Visual effect labs

A demo for "create a menu system for reversing a yrs action and displaying the change in the same way zapgui does", taking the zap egui project as the reference. Not started. The docs this used to point at are no longer in the tree.

## Server test mode (roll back everything)

For e2e testing a client against a real server without touching real server state. Idea: the server can be started in, or switched into, a mode where it holds one long transaction open (or wraps the whole session in one), accepts all the normal requests, and rolls the transaction back at teardown. Same shape as the app's `DbManager.beginExternalTransaction()` hook.

Not started. Open questions: whether it is a startup flag, a request on the wire, or both; how the rollback is triggered (a request, a signal, a timeout, connection close); what happens to connected-but-untracked clients while test mode is on.

Depends on nothing yet, but the shape of "server-side transaction I can hold open" is the same primitive the export / import / reconcile flow needs, so worth designing both together when either lands.

## Offline on purpose (parked)

New connection-state variant for "offline on purpose". Same as Offline from the UI's point of view but the reconnect task skips it. Three pieces: add the variant, guard the reconnect check so it does not poll, and add a "go online" exit (a matching method or a reload).

Won't persist across reload; a reload always re-enables reconnect. Accepted because a real user going offline on purpose is rare enough that a reload as the exit is fine. Test scenarios that need "offline" should kill the server instead.

Not started.

## Research known bugs from similar apps

Adjacent apps share the same fundamental problems: CRDT sync, offline editing, block-based editing, drag reorder, search, backlinks, import/export. Notion, Obsidian, Logseq, AnyType, Roam and the open-source CRDT projects all have public bug trackers and post-mortems. Research the bugs and complaints that are architecturally relevant, then write tests that reproduce the user action. If the test passes, the app handles it. If it fails, a real bug was found before a real user could hit it.

The goal is not coverage or fixing every bug. It is widening the categories of bug you know to look for. The audit list in `docs/2026_10_31_cqrs_and_server_audit_findings.md` holds the bugs you already know about; this is a strategy for finding the ones you do not.

Not started. The hard part is the filter: "what is relevant" is a function of how well you understand your own code.
