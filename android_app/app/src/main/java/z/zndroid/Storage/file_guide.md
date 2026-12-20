# Storage - file guide
Checked 2026-12-20.

Key-value storage on top of the DB, and the session id.

- StorageAccess.kt: read/write key_value_storage rows, RummageResult-based reads. Entry point for KV.
- StorageInitializer.kt: creates the KV table and storage extras on init.
- SessionManager.kt: persistent session id; increments once per process start on initialize.
- StorageKey.kt: all key names.
- FastStorageKey.kt: which keys may live in memory.
- FastStorage.kt: in-memory copy of those keys (SESSION, CURRENT_DOC).
- RummageResult.kt: sealed result of a KV read.

Entry points: StorageAccess.kt, SessionManager.kt.
