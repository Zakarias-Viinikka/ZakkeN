package z.zndroid.sync.owner_of_interacting_with_server

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uniffi.protocol.Col
import uniffi.protocol.EditColInRowWhereIn
import uniffi.protocol.GetDataIn
import uniffi.protocol.InsertDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import rustlib.client_table_blueprints.newKeyValueItem
import z.zndroid.DbManager
import z.zndroid.db.schema.KeyValueStorageTableSchema

/**
 * Android's counterpart to web's SyncMode::NeedsReconcile.
 *
 * Separate from [ConnState] on purpose: ConnState is the socket's opinion of
 * itself, this flag is "the local dataset must not sync, no matter how healthy
 * the socket is". Right now only import flips it; every other destructive verb
 * on Android (reconcile, wipe-self) ends in a fresh server pull that clears it.
 *
 * Once set:
 *  - syncMayRun() returns false, so send/receive/apply/bootstrap all stop.
 *  - The nav banner shows "out of sync" just like Lonewolf.
 *  - Recovery is reachable and the fix paths clear the flag.
 *
 * Persisted in key_value_storage. Recorder order matters: MainApplication reads
 * this before connectToSocket, so a restart while gated stays gated.
 */
private const val TAG = "NeedsReconcile"
private const val KEY = "needs_reconcile"

private val needsReconcileFlow = MutableStateFlow(false)

val needsReconcile: StateFlow<Boolean> = needsReconcileFlow

/** Read the flag from the db. Call once at startup, before any sync. */
suspend fun loadNeedsReconcile() {
    val state = if (DbManager.executeNative { }.isSuccess) {
        try {
            readFromDb()
        } catch (e: Exception) {
            Log.e(TAG, "loadNeedsReconcile: read failed", e)
            return
        }
    } else {
        false
    }
    needsReconcileFlow.value = state
}

/**
 * Import sets this. Not a suspend on purpose: callers have already finished
 * their transaction; the caller writes the persisted value inside that same
 * transaction before the whole thing commits. See [persistNeedsReconcile].
 */
internal fun setNeedsReconcileInMemory(value: Boolean) {
    needsReconcileFlow.value = value
}

/**
 * Write "true" into key_value_storage. Must run inside the caller's
 * transaction so a rolled-back import also rolls back the flag. Set the
 * in-memory value separately AFTER the transaction commits.
 */
internal suspend fun persistNeedsReconcile(value: Boolean) {
    val existing = DbManager.getData(GetDataIn(
        KeyValueStorageTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.XEqualY(KeyValueStorageTableSchema.key.name, KEY)),
        listOf(KeyValueStorageTableSchema.id.name)
    )).getOrThrow().rows
    if (existing.isEmpty()) {
        DbManager.insertData(InsertDataIn(
            KeyValueStorageTableSchema.TABLE_NAME,
            newKeyValueItem(KEY, if (value) "true" else "false")
        )).getOrThrow()
    } else {
        DbManager.editColInRowWhere(EditColInRowWhereIn(
            tableName = KeyValueStorageTableSchema.TABLE_NAME,
            whereClause = SelectArguments.Single(SelectArgument.XEqualY(KeyValueStorageTableSchema.key.name, KEY)),
            column = KeyValueStorageTableSchema.value.name,
            newValue = Col.Text(if (value) "true" else "false")
        )).getOrThrow()
    }
}

/** Clears the flag. Used after the recovery paths land in a fresh server pull. */
suspend fun clearNeedsReconcile() {
    if (!needsReconcileFlow.value) return
    if (DbManager.executeNative { }.isFailure) return
    try {
        persistNeedsReconcile(false)
        needsReconcileFlow.value = false
    } catch (e: Exception) {
        Log.e(TAG, "clearNeedsReconcile: write failed", e)
    }
}

private suspend fun readFromDb(): Boolean {
    val row = DbManager.getData(GetDataIn(
        KeyValueStorageTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.XEqualY(KeyValueStorageTableSchema.key.name, KEY)),
        listOf(KeyValueStorageTableSchema.value.name)
    )).getOrThrow().rows.firstOrNull() ?: return false
    val col = row.cols.firstOrNull() ?: return false
    return (col as? Col.Text)?.v1 == "true"
}
