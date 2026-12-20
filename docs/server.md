# Server

Written 2026-11-29 from the docs it replaces. The last real check
against the code was 2026-11-14, so treat anything here as possibly
stale.

## Layout

zakken_server is a workspace in three folders. shared/ holds
server_errors and server_protocol. server_side/ holds db (package name
db_core), server_core, love_letter_parser and queue. client_internals/
holds shared_internals.

## db_core

Schemas and db operations, nothing else. Schemas live in
db/src/db/schema/, one file per table with a tbl_ prefix:
tbl_registered_users, tbl_love_letters_from_clients,
tbl_unsent_love_letters, tbl_socket_testing_table. The pages, logs and
key_value_storage tables are not here. db_core depends on
client_table_blueprints and uses its tbl_pages, tbl_logs and
tbl_key_value_storage, so client and server agree on those by
construction.

schema/migration/ holds the server's own schema migrations, built
2026-12-05 by mirroring the web client's system. schema_versions.rs lists
the versions (currently Version0 and Version1), schemas/ has one module
per version describing every table, and current.rs picks the newest.
helpers.rs creates a version's tables from scratch;
update_from_old_schema.rs walks one version forward at a time;
db_actions_for_schema_version_table.rs reads and writes a single-row
schema_version table. main_for_bringing_the_db_to_the_newest_schema_version.rs
is the entry point: a db with no pages table is created at the current
version, anything else is read from its stored version and walked
forward.

Version1 exists because pages.page_status (a yrs blob) became
page_is_disabled (text). Its update writes 'false' into every existing
row rather than decoding each blob, so pages that were disabled under the
old layout come back enabled. That was a deliberate trade. test.rs
migrates a seeded version0 db and asserts every table matches a fresh
one.

Operations live beside schema, one file per concern: user_registration.rs,
operations_love_letters.rs, operations_pages.rs, operations_logs.rs,
operations_key_value.rs, apply_letter.rs, operations_reset_world.rs.

apply_letter.rs is the server's equivalent of cqrs's executor. It is
small because the server's job is small: it receives a snapshot, not a
character diff. CreateNewPage inserts a row, and merges instead if the
page already exists. Everything else loads the page's blob, merges the
snapshot in through BossOfYrs::merge_with_snapshot, and saves.
DisablePage is the exception: pages.page_status became the text column
page_is_disabled, so it writes "true" and merges nothing.
ChangeMainMenuStatus is the same kind: it writes the pages row's
is_main_menu_page and merges nothing (the server keeps no per-block
rows). Neither deliberately calls cqrs's builder.

## server_protocol

The server's own Message, Response, Request and payload structs. Not
z_db's - that one belongs to the browser. lib.rs is pure re-exports.

Requests: Register, Login, SendLoveLetter, GetAllYrsPages, Ack,
GetMyUnsentLetters, WipeDataset, ResetWorld, GetCurrentDrift, Export,
ImportPages, ListExportZips, and the four reconcile reads
GetPageFingerprints, GetPagesByIds, GetReconcileVersion and
ReconcileLetters.

Responses: a Reply carrying message_id, request and payload; a
LoveLetterFromServer carrying one letter plus the drift version the
server is on; TheDriftVersionChanged carrying the new version and
reason; and TheWorldWasReset carrying the same two fields. The last two
are sent just before the server closes that socket; TheWorldWasReset is
the one a ResetWorld causes.

Message carries an optional drift_version alongside the id, request and
payload. The executor checks it on every request except Register, Login,
GetCurrentDrift, the four reconcile requests, ImportPages,
ListExportZips, WipeDataset, ResetWorld and the socket's own internal
pulls. Wipe and ResetWorld are exempt because the client that wants to
adopt itself onto the server is stale by definition, and both mint a new
version themselves. None means
the client has not learned the version yet and is only legal on those
exempt requests.

Every reply payload is bincode-encoded Result<T, ServErr>, so success
and failure are distinguishable on the wire. ServErr is the server's
own error type, not z_db's DbError. Frames on the socket are JSON;
builders.rs decodes them.

Drift solution is an enum with two values, WipeSelfAndAdoptServer and
Reconcile. It lives on the drift_version row, is picked by whoever
causes the drift, and travels in the login reply. Absent means the user
picks manually, and that picker is not built.

## queue

Job, Priority, QueueManager. No db knowledge. Every request goes
through it, carrying the socket id. The socket's internal go-pull is
submitted the same way, with message_id 0. Priority is currently dead:
nothing uses Important and every request goes in as Normal.

## telephone

A module inside server_core, not a crate. Owns the socket id to
{ notify sender, user name } map. The channel carries a TelephoneCommand
enum: GoPullYourUnsentLetters, TellTheClientTheDriftVersionChangedThenClose
(your drift version is stale; ask the executor for the current one, tell
the client, close) and TellTheClientTheWorldWasResetThenClose (the same,
but the client is told TheWorldWasReset). notify_drift sends the
drift-changed one to every logged-in socket except the caller's own; wipe
calls it after bumping. notify_world_reset sends the reset one to every
logged-in socket including the caller's, and ResetWorld calls it. The letters
stay in the db. The telephone has no db knowledge, so it can never take
the db lock, which fixes the lock order at db-then-telephone. Every
method talks to one task that owns the map.

## server_core

The shared state is Arc<Mutex<LiveForever>>, passed straight to the
queue executor, with no wrapper struct. main.rs is wiring: it opens the
log channel, builds the telephone, makes the two queue channels, starts
the executor, and serves the axum route /ws on port 3000. setup.rs opens
the db, brings it to the newest schema version, and bumps the session id.
allowed_requests/ dispatches on Request, one file per request.
logging.rs holds the log helpers, and the executor drains the log
channel and writes the rows.

Startup used to create each table if missing, which silently did nothing
for a table that already existed. That is why a db created before the
page_status rename kept failing inserts with "no column named
page_is_disabled". The per-table create helpers are gone; the migration
chain owns every table shape now.

## Register, login, and who may talk

A client opens a socket and sends Register (creates an account, refuses
if the name is taken) or Login (identifies this socket as that user).
The socket registers its notify channel at birth, so Login only has to
attach the name to the socket id and notify that socket once. Before
login a socket can only register or log in; do_request refuses
everything else.

Login replies with LoginReply { drift_version, drift_reason,
drift_solution }. Wipe replies with the same shape.

## Delivery

Two triggers, both event-driven. Nothing polls.

On a new letter: the server deserializes it, applies it to the pages
table, stores it in love_letters_from_clients, then walks every
registered user. The sender is skipped. Every other user gets an unsent
row, online or not. Then it notifies every connected user except the
sender. A notified socket submits GetMyUnsentLetters for its own user
through the queue, gets back every letter still rowed for it, and pushes
each one to the client as its own LoveLetterFromServer message, so each
is applied and acked on its own.

On Login: the same notify fires once, so a socket pulls its backlog the
moment it logs in. Rows stay until acked, so a dropped connection gets
the letter again on reconnect and the client dedups by letter_id.

On Ack: the server deletes that user's unsent row for that letter. It is
the only thing that removes a row.

## Drift version

The server owns a drift_version table (id, version, reason,
drift_solution); key_value_storage points at the current one under the
key drift_version_id. Minted at startup if absent, as server-<unix_micros>.
Wipe mints a new one carrying the caller's chosen drift solution.
Adopt does not bump yet.

The per-request gate: the client's claimed drift_version rides in the
Message envelope, travels through the queue on the Job, and the executor
compares it to the current row before dispatch. Mismatch is refused with
ServErr::DriftVersionMismatch. The exemptions are listed under
server_protocol above.

Job carries where_the_request_came_from (FromAClient(Option<String>) or
FromTheServer), so the executor can tell a real client request from the
socket's own pulls.

## Reconcile

Four requests, all exempt from the drift check. GetPageFingerprints
returns each page's fingerprint plus the current drift version,
GetPagesByIds returns full page data, GetReconcileVersion returns the
current reconcile version, and ReconcileLetters takes a batch of love
letters and checks them against target_drift_version and
target_reconcile_version inside the handler.

Fingerprint is SHA-256 of raw page bytes, from a shared helper in
drift_guard_and_ops/shared, called by both sides. Hashing bytes rather
than decoded block texts means a page with identical text but a
different yrs encoding still shows as a mismatch. That is an accepted
tradeoff: cheaper than decoding every page.

reconcile_version lives in key_value_storage, is "0" if never bumped,
and is strictly monotonic. It is bumped inside the same transaction as
the batch. It prevents two reconcilers from both succeeding off the same
snapshot: whichever lands first bumps, the second is refused with
DriftVersionMismatch. Reconcile does not bump drift_version, so other
clients are not disrupted.

The handler structure: main_for_accepting_a_letter (was accept_letter)
wraps its single apply_one_letter call in its own transaction.
reconcile_letters decodes the whole batch first, opens one transaction,
checks both target versions, loops apply_one_letter, bumps
reconcile_version, commits, then notifies every connected socket except
the sender's once. apply_one_letter does not open its own transaction;
the caller owns it.

## ResetWorld

Request::ResetWorld (no payload) is the dev tool that puts the whole
world back to a known state. allowed_requests/reset_world.rs wipes every
table, mints a new drift version with reason "the world was reset" and
drift_solution WipeSelfAndAdoptServer, inserts the three seed pages
server-side (operations_reset_world::seed_three_pages, the titles and
bodies hard-copied from the web client's dev_actions::insert_three_pages),
then calls telephone.notify_world_reset(None). Every connected socket,
the caller's included, gets TellTheClientTheWorldWasResetThenClose: each
asks the executor for the current drift version, sends the client
Response::TheWorldWasReset, and closes. The caller gets its LoginReply
before the push, because the socket's own notify lands after the reply
is sent.

Web handles the push by running wipe_local_and_pull_from_server and
reloading, so it re-registers (the reset deleted registered_users) and
bootstrap pulls the seeded pages. Android drops the push with a log
warning and learns about the reset at next login, same as any server
wipe.

## Export

Export runs on the server, not the client. The web client has no OS file
access and a full dataset plus a zip can exceed wasm heap, so the client
sends Request::Export (no payload) and the server does the folder work
with the files it already has. Dispatched to
allowed_requests/exp_and_import.rs::export_all_pages.

Server side: clears export_temp/ and export_temp.zip relative to the
server's launch dir, reads every enabled page through
operations_pages::get_all_enabled_pages, unpacks each page's blob with
get_blocks_for_page, and writes export_temp/<page_id>.json as a JSON
array of { block_id, content, metadata, frac_index, is_main_menu_page }.
frac_index is the block's position in the decoded order. It then zips the
folder, copies the zip into ~/Downloads (or the working directory when
HOME is unset) as zakken_export_<date>.zip, and deletes both temporaries.

Disabled pages are skipped. "Enabled" means the page_is_disabled column
reads "false" - the column's name says deleted, not disabled.

ListExportZips reads that same folder and returns each
zakken_export_*.zip as a file name plus the server's path, so a browser
that cannot see the folder can still offer the files. A missing folder is
an empty list, not an error.

Import is the other half: ImportPages reads a zip by path, a batch of
pages at a time. The full flow, and what it still gets wrong, is in
`docs/import_export_plan.md`.
