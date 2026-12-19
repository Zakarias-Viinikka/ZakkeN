# Sync and drift

Written 2026-11-29 from the docs it replaces. The last real check
against the code was 2026-11-14. Treat it as possibly stale.

The server side of the same machinery is in server.md. The failure modes
are in known_issues.md.

## The domain in one paragraph

The domain is pages and blocks. A page is a list of blocks; a block is
text plus metadata. Every page's state lives in a yrs CRDT doc, and the
sqlite mirror is queryable but not authoritative. Edits are described as
love letters: a serialized intent the client sends to the server so both
sides agree on what changed. The client stores its own copy in
client_love_letter while the server tracks which registered clients have
received which letters.

## Lineage

The dataset is everything the user owns: all pages and blocks. The
server holds one copy, each client holds another. Each page is a CRDT
document serialized to a blob, and the client's sqlite tables
(every_block_in_existence and friends) are mirror rows, a queryable
shadow rather than the truth. Edits travel as love letters, each
carrying a small blob update.

Lineage is the concept everything else hangs off. A yrs update refers to
items by (creator id, clock), so two docs share a lineage only if one
descends from the other's actual bytes. A doc rebuilt from plain text,
which is what import does, has a new lineage even when it looks
identical on screen. An update from one lineage cannot merge into
another: either it parks as pending forever and edits silently vanish,
or it unions the two copies and duplicates every block id.

The rule, everywhere: never merge across lineages. When two sides must
agree, one side takes the other's blob, or builds edits on top of the
other's blob.

## Drift version

A drift version is the number that says which dataset lineage the server
is on. The server owns a drift_version table (id, version, reason,
drift_solution) and key_value_storage points at the current one. It is
minted at startup if absent as server-<unix_micros>, and wipe mints a
new one carrying the caller's chosen drift solution. Adopt does not bump
yet. Because the value comes from the clock, even a deleted db file
yields a new one, which gives the db-deleted case for free.

The per-request gate: every Message from a client carries an optional
drift_version, it travels through the queue on the Job, and the executor
compares it to the current row before dispatch. Mismatch is refused with
ServErr::DriftVersionMismatch. Register, Login, GetCurrentDrift, the four
reconcile reads, and the socket's own internal pulls are exempt. None
means the client has not learned the version yet and is only legal on
those exempt requests.

Drift solution is an enum of WipeSelfAndAdoptServer or Reconcile. It is
picked by whoever causes the drift and travels in the login reply.
Absent means the user picks manually, and that picker is not built.

## Client-side state

drift_guard_and_ops/client/ (package drift_guard_client) owns
ConnectionStatus: Offline, Connecting, FailedToConnect, Connected,
LoneWolfAndOffline, Lonewolf, plus TwoTabs and LoggingIn. The web app's
ConnState is a pub use of it.

The sync mode is Connected or NeedsReconcile. Gating means refusing sync
work while the mode says not to run. Sync work means sending letters,
applying or acking received letters, bootstrap and pulling. Local edits
keep working while gated and pile up in client_love_letter. Every entry
into NeedsReconcile records a reason (server changed, imported, you
wiped, wipe incomplete, adopt incomplete, reconciling, reconcile
incomplete, rejected twice); entering with no reason is a bug.

Lonewolf is ConnState::Connected combined with
SyncMode::NeedsReconcile: the socket is up and logged in, but syncing is
stopped. It is not a third mode. LoneWolfAndOffline is the template's old
NeedsReconcile name for "gated with the socket down".

The single gate predicate is sync_may_run(), true only when
CONN_STATE is Connected. Mode and reason persist to localStorage and
load on boot, so a reload into paused stays paused; Connected is never
persisted. The gate is wired into four sites:
main_send_unsent_love_letters, the sender loop, the receive handler, and
the apply closures.

complex_state/conn_state.rs and complex_state/drift_version.rs hold the
two pieces that many files touch. The rule is a global getter and setter
with the plexget_ / plexset_ prefix. drift_version.rs holds the cache
and the db in one file: plexget_drift_version() panics if the cache is
not warm, which is only legitimate after login;
plexget_drift_version_from_db() is the async read for the login
comparison; plexset_drift_version writes both.

## What happens on login

After a successful login the client compares its stored version against
the server's. No stored value means store the server's and continue.
Equal means continue. Different means enter_lonewolf(reason), which sets
NeedsReconcile, shows a popup once per mismatch, and starts the lonewolf
retry. The new value is not stored.

Connected is only set after login AND the drift comparison finish, which
is what LoggingIn exists for.

## Transitions

Entering NeedsReconcile is done before any destructive step, and it is
left only after the last step succeeded. Mode lives in localStorage and
the data in the db, so the two cannot change together atomically; this
ordering makes every crash land on the safe side.

Every transition into Connected writes the persisted mode only, not the
in-memory signal, and then reloads. The gate therefore stays closed
until the reload and no extra flag is needed. That reload goes through
one function, restart_sync_stack(), so Android can swap it.

Every destructive local write is: flush the batcher, then one
run_exclusive closure, then inside it one db transaction. No network
I/O inside the closure. Verbs do network work first and local writes
last. Nothing that calls run_exclusive may be called from inside a
closure, or it deadlocks; use the pure builders plus apply_merge_plan.

Reconnect: the socket task waits for a "try now" signal from
owner_of_interacting_with_server/main_for_reconnecting_automatically/,
a one-second polling task that asks the router to attempt_reconnect when
ConnState is one of the offline states. The first connection fires
immediately after setup so the loop's first tick is not a visible delay.

The lonewolf retry runs the session establishment up to three times, two
seconds apart, silent on success. It exists because after the server
says the dataset was replaced, this socket's server-side stamp is stale,
so a fresh login on the same socket is needed before any verb can talk to
the server.

## Reconcile

Reconcile brings a gated client and the server back into one lineage per
page, letting the user decide conflicts. It is one running process, a
single async verb, not a plan object. The client is the driver and the
server only answers small questions.

Shape: the client sends every local page's fingerprint plus the current
reconcile version. The server replies with its own fingerprints and the
pages the client did not list. Mismatched pages are fetched in full. One
card per mismatch, with use mine / use server's / open diff. On finish
the client checks that local data has not changed since the mount, builds
a plan per resolved page through the planner, sends the whole batch as
ReconcileLetters, wipes locally, and reloads. The reload re-logs-in and
pulls the fresh dataset back, adopting the server's drift version.

Fingerprint is SHA-256 of raw page bytes, from
drift_guard_and_ops/shared, called by both sides. Hashing bytes rather
than decoded texts means a page with identical text but a different yrs
encoding still shows as a mismatch; that is an accepted tradeoff,
cheaper than decoding every page.

reconcile_version lives in key_value_storage, is "0" if never bumped and
strictly monotonic. It is bumped inside the same transaction as the
batch, so two reconcilers cannot both succeed off one snapshot. Reconcile
does not bump drift_version, so other clients are not disrupted and each
lonewolf client reconciles separately.

Planner: drift_guard_and_ops/client/src/reconcile_planner/, pure and
synchronous. It loads the server blob into a scratch BossOfYrs with a
unique actor name, LCS-aligns initial against target blocks, walks the
hunks generating edit / remove / create letters, applies each to the
scratch, and self-checks that the final block texts equal target. There
is no MoveBlock; a reorder becomes remove plus create.

The diff UI is web_diff_viewer, ported into the /reconcile page. Left is
the server's texts as a frozen reference, right is the local texts and
the editable result, so reading left to right is old to new and pressing
Done without touching anything keeps the user's own work. The result is
built on the server's blob.

## The verbs

Export writes a JSON backup. Import replaces local data from a backup.
Wipe server empties the server. Adopt makes the server take this
client's pages byte for byte. Reconcile compares local against server
page by page and merges. Reset world (dev tool) puts the server back to
empty plus the three seed pages and makes every connected client wipe
itself and adopt it.

## Reset world

Request::ResetWorld is the one verb that does not go through lonewolf at
all. The server wipes every table, mints a new drift version with reason
"the world was reset" and drift_solution WipeSelfAndAdoptServer, and
seeds the three seed pages itself (operations_reset_world.rs). It then
pushes Response::TheWorldWasReset to every logged-in socket, the caller's
included, and closes each socket.

The web client's spontaneous owner answers TheWorldWasReset by calling
db::dev_actions::wipe_local_and_pull_from_server() (drops pages, blocks,
client_love_letter, seen_server_letters and the stored drift version) and
reloading. The reloaded client has no user id, re-registers (the reset
deleted registered_users), and bootstrap pulls the seeded pages. Android
drops the push with a log warning and learns about the reset at next
login through the drift mismatch, like any server wipe.

Not built: the automatic wipe on drift_solution = WipeSelfAndAdoptServer
at login. ResetWorld works without it because the push does the wiping.

Wipe, adopt and reconcile all start by setting NeedsReconcile and stay in
it until they succeed. Destructive verbs only run in the tab that holds
the two-tab lock; export may run anywhere, in any mode.

Built today: wipe (server side), reconcile (end to end, 2026-11-11),
and export and import in a rough form.

Import has not implemented this yet. It should mark the client as
disconnecting before it touches anything, so a failure cannot leave it
half-trusting the server. If it fails, the transaction rolls back and
the client enters lonewolf rather than staying connected, and the user
is told to reconcile back. The local data survives either way; lonewolf
is what guarantees the client stops syncing against a server it is no
longer sure about.

Not built: adopt, the automatic wipe on
drift_solution = WipeSelfAndAdoptServer at login, and the picker for
drift_solution = None.

On Android, `enter_lonewolf` is a debug command only (the e2e harness uses
it); no user-facing path exists. The recovery screen is reachable from the
nav banner while Lonewolf / LonewolfAndOffline, and from the
`needs_reconcile` banner after an import. Older text follows.

On Android, entering lonewolf has no user-facing path at all yet. There
is a debug-only broadcast receiver (`z.zndroid.debug.ENTER_LONEWOLF`)
that flips the state and nothing else, built for the cross-client e2e
harness. It deliberately does not bump the drift version: a bumped
version outlives a restart and Android has no reconcile to get out of it.

## freeze_doc

yrs grew two functions for the import / adopt / reconcile work.
freeze_doc(FreezeDocInput) -> BossOfYrs builds a fresh doc from a plain
block list; freeze_doc_builder(boss) -> FreezeDocInput reads a live doc
back into one. FrozenBlock carries block_id, content and meta, and has
no frac. File order is the order; fracs come from the rebuilt doc. They
live in yrs/src/yrs_wrapper/freeze_doc_main/ and are re-exported from
lib.rs. Tests in yrs/tests/freeze_doc_tests.rs.

Wherever an older plan says from_hard_copy or to_hard_copy_blocks, read
freeze_doc / freeze_doc_builder.
