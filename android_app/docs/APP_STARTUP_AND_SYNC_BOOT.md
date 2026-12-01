# What happens when the app starts

Written 2026-12-01, checked against `MainApplication.kt` and the sync
`Core.kt` the same day.

Startup is one coroutine and it gates everything. Nothing in the app may
assume the database exists before `DbManager.awaitReady()` returns.

## The order, and why it is this order

`MainApplication.onCreate` first calls the four uniffi `uniffiEnsureInitialized`
functions (protocol, db, blueprints, server_link) so the native libraries are
loaded and version-checked before anything touches them.

Then, on a `Dispatchers.IO` coroutine with a `SupervisorJob`:

1. `DbManager.init` - opens the database, runs `MigrationManager`, initialises
   storage. It sets its own `db` field only after all of that succeeds.
2. `DbManager.awaitReady()` - which throws if init failed, rather than
   hanging.
3. `SessionManager.initialize()` - reads the stored session counter, sets
   `currentSessionId` to stored + 1 synchronously, persists it.
4. `loadNeedsReconcile()` - the "do not sync" gate, read from
   `key_value_storage`.
5. `connectToSocket()` - dials the server.

Step 4 must come before step 5. The socket comes up ready to run, so
`syncMayRun()` has to be false already when the first login reply or pushed
letter arrives; otherwise an imported dataset would sync before the user
reconciles it.

A failure anywhere in that sequence is logged as
`MainApplication: DB init failed; app is running without a database`. The
process is not killed. Every DB call then fails with NotReady and the UI is
expected to show a popup; it does not attempt recovery.

## How the URL is chosen

`connectToSocket` takes the first of:

1. `serverUrlOverride()` - debug builds read
   `/data/data/z.zndroid/files/server_url_override` and fail loudly if the
   file does not start with `ws://`; release always returns null. Never
   persisted to `key_value_storage`.
2. The stored `server_url`.
3. `mintServerUrl()` - writes `BuildConfig.SERVER_URL_DEFAULT` (from
   `local.properties`, gitignored) if set, otherwise `ws://127.0.0.1:3000/ws`,
   into `key_value_storage` and returns it, so it is visible and editable in
   Database Inspector.

The override is what the e2e harness uses: it writes the file with `run-as`
and pairs it with `adb reverse`. A phone without the override on a LAN dev
setup dials the PC's IP, which is why the emulator must use the override -
`local.properties` points at the LAN IP.

## What starting the link starts

`ServerLink.connect` returns a handle, and four tasks are spawned against it:
auto-reconnect (a 1 s poll, calling `attemptReconnect` only in `Offline`,
`FailedToConnect` and `LonewolfAndOffline`), the drift-changed owner, the
sender, and the receiver.

`linkStarted` is an `AtomicBoolean` compare-and-set, so a second
`connectToSocket` after a successful start does nothing. A failed
`ServerLink.connect` logs, resets the flag, and returns without throwing -
sync being down is not a startup failure.

## What this means when writing code

- Anything that reads the database must `awaitReady()` first, and should
  treat a failure as "show the user", not "retry in a loop".
- `needsReconcile` is loaded before the socket on purpose. Do not move that.
- The sync tasks live on `syncScope`, not on any composition scope, so a
  screen going away never cancels sync.
- A letter arriving for an open page merges into its live doc through
  `OpenPageRegistry`; see `AI_READ_THIS.md`'s server-sync section.
