# What is left of the sync-recovery port

Written 2026-11-04 as a twelve-step plan, cut down 2026-11-29 to the
steps that are still unbuilt. The rest is in the code. Re-read 2026-12-01:
the web side of this is unchanged, and Android's position is at the bottom
under "Android today".

The domain reasoning this plan used to carry - dataset, blobs, lineage,
sync mode, gating, lonewolf, the verbs - is in sync_and_drift.md. The
server side is in server.md. Read those first if any of this reads as
shorthand.

What is built: the sync mode and the gate predicate, reconnect and
re-login, lonewolf and enter_lonewolf, the drift version and its
per-request check, the drift-changed push, wipe (server side),
reconcile end to end, and export and import in a rough form.

## Rejections are not handled the way this plan wanted

The plan said: retry the same letter once immediately, and if the retry
is also rejected, enter lonewolf with a RejectedTwice reason.

What the sender does instead: transport failures leave the row and stop
the loop, and the next kick tries again. Server errors retry the same
row on each kick, and after three consecutive failures on the same
letter it pops once telling the user to copy anything they are afraid of
losing and reload. It does not enter lonewolf, and it does not have a
RejectedTwice reason.

Decide whether that is good enough or whether the planned shape is
wanted. If the planned shape is wanted, the sender has to classify
rejections first: "not logged in" triggers a fresh login instead of
counting, and a "dataset changed" rejection means enter_lonewolf rather
than counting.

## Session-ready flag

Not built. Without it, a send can slip through in the window between
"login returned" and "the client's own drift comparison finished", and
that is exactly the window where the client does not yet know it is
stale.

The flag means "login AND the drift comparison both completed on this
socket". It goes false on any ConnState other than Connected and at the
start of every reconnect. Sending requires it as well as sync_may_run().

## CURRENT_LOGIN_GENERATION

Not built. The verbs that finish against the server need to know which
drift version this login saw, so a static holding the login's value is
meant to sit beside the stored one. The stored value is written only
when wipe, adopt or reconcile completes.

Neither a search for session_ready nor a search for
CURRENT_LOGIN_GENERATION finds anything in the web client today.

## drift_solution at login

The enum exists on the server (WipeSelfAndAdoptServer, Reconcile), it
lives on the drift_version row, is picked by whoever causes the drift,
and travels in the login reply. When it is absent, the user is meant to
pick manually.

The client ignores it. A mismatch always enters lonewolf, whatever the
solution says. The picker for the absent case is not built.

## Wipe, client side

The server side works: it unregisters everyone, mints a new drift
version carrying the caller's chosen solution, and tells every other
connected socket before closing it. The dev-panel button exists.

What the plan wanted on top of that, still unbuilt: on success, delete
all client_love_letter rows, clear the seen set, store the new drift
version, and set CURRENT_LOGIN_GENERATION. The pending letters have to
go, because they describe edits to pages the server no longer has, and
sending them later gets them rejected. On failure the mode stays
NeedsReconcile with a wipe-incomplete reason so the user can rerun.

## Adopt

Not built at all. There is no adopt request variant on the server; the
protocol ends at drift_solution naming it.

The intended shape: the server discards its dataset and takes this
client's blobs byte for byte, so both sides end up in one lineage with
no rebuilding. Client side: set NeedsReconcile, flush, read all local
pages under run_exclusive, drop disabled ones, capture id, flag and blob
per page, send. On success verify the local blobs still equal what was
captured, then delete client_love_letter rows, clear the seen set, store
the new drift version, set Connected and restart_sync_stack().

Error handling: leave the mode as it is and tell the user the server may
be partly written and that adopt is safe to rerun. If the verification
at the end fails, abort and stay gated.

Adopt does not bump the drift version yet, although it should: it is a
second thing that replaces the server's whole dataset.

See also the adopt-racing-with-concurrent-edits entry in todo.md.

## End-to-end checks that were meant to gate all of this

Not written. Use two browser profiles with different usernames, because
the two-tab lock stops two tabs in one profile.

1. A wipes the server. B gets the drift-changed push, becomes lonewolf,
   its edits queue and nothing is sent, and A's own data is intact.
2. A adopts. B reconciles. B's pages come back byte-different but
   content-identical, or as conflicts in the viewer. Afterwards edits on
   both sides converge.
3. A exports, B imports into a fresh profile and reconciles against the
   existing server. Identical pages take the server blob and edits flow
   both ways.
4. Edit the same page on both sides while one is gated, then reconcile
   choosing "mine" once and "server's" once.
5. Delete the server db file and restart. The client reports a mismatch
   at its next login and is gated, not silently syncing.
6. Provoke a rejected letter and confirm whatever the rejection policy
   ends up being.

If a page's edits stop arriving after any of these, suspect lineage
first: look for a path that merged one doc into another of a different
lineage.

## Android today

Android mirrors web's `owner_of_interacting_with_server/` file by file, so
the unbuilt items above apply to it equally. Where Android differs:

- The gate is `syncMayRun()` = `ConnState.Connected && !needsReconcile`,
  with `needsReconcile` in `key_value_storage` and loaded at startup
  before the socket connects. It is set by import and cleared by the two
  recovery paths that end in a fresh server pull.
- The recovery screen (`MainPages/RecoveryPage.kt`) offers server-wins
  reconcile and wipe-self-and-adopt-server. A debug build adds wipe-server.
  It is reachable from the nav banner while Lonewolf / LonewolfAndOffline,
  and from the same banner when `needsReconcile` is true while connected.
- `enter_lonewolf` exists only as a debug command for the e2e harness; a
  user cannot reach it.
- None of the end-to-end checks above have been run against Android. The
  cross-client suite covers connect, login, receive and reset only. The
  send path (Android edit → server → web) is unverified.