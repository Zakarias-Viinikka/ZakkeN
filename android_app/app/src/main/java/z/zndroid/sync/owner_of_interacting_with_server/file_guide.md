# sync/owner_of_interacting_with_server - file guide
Checked 2026-12-20.

Sync with zakken_server. One file per file of web's cqrs_state_synchronization/web_interface/src/owner_of_interacting_with_server/, plus Android-only recovery glue.

- Core.kt: connectToSocket(), url choice, auto-reconnect and drift-changed loops. Entry point at app start.
- Login.kt: login/register, afterLogin, drift version adoption, enterLonewolf.
- SendLoop.kt: drain client_love_letter oldest-first and send; kickSend wakes it.
- ReceiveLoop.kt: applies pushed letters, pulls unsent after login, handles TheWorldWasReset. Exposes worldResetTick and menuTickFlow. Entry point for inbound data.
- ApplyLetter.kt: applies a LoveLetter to yrs plus mirror; one builder + executor per letter kind; merge into open page under EditingLock. Never writes client_love_letter.
- MirrorFix.kt: port of web's diff/check_diff.rs and fix_if_mismatch.rs. fixIfMismatch rebuilds a page's every_block_in_existence rows from its yrs doc after a received merge when the two disagree.
- SeenLetters.kt: dedupe set plus seen_server_letters persistence.
- SpontaneousInbox.kt: Channels from the Rust callback thread to the coroutine loops (drift changed, world was reset).
- SyncListener.kt: LinkListener implementation, forwards Rust callbacks to SpontaneousInbox.
- ConnState.kt: connection state enum, colour, setConnState, syncMayRun.
- KeyValue.kt: read/write key_value_storage for sync keys.
- NeedsReconcile.kt: persisted "do not sync" flag; loadNeedsReconcile, persistNeedsReconcile, clearNeedsReconcile.
- Bootstrap.kt: startOverFreshGuard, applyBootstrapPage for the empty-local first pull.
- Reconcile.kt: loadAndClassify, verifyNothingChangedSinceMount, sendReconcileBatch.
- Recovery.kt: the recovery actions (server wins, wipe local and adopt, debug wipe server). wipeLocalAfterWorldReset is the in-app ResetWorld handler.

Entry points: Core.kt (connect), ReceiveLoop.kt (inbound), Recovery.kt (recovery screen actions).
