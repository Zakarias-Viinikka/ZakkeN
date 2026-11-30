package z.zndroid.importexport

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import rustlib.data_builder_for_operations_that_need_to_be_correct.buildMergeNewPage
import rustlib.my_yrs_lib.FreezeDocInput
import rustlib.my_yrs_lib.FrozenBlock
import rustlib.my_yrs_lib.freezeDoc
import uniffi.protocol.Col
import uniffi.protocol.DeleteRowIn
import uniffi.protocol.GetDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import z.zndroid.DbManager
import z.zndroid.Storage.StorageAccess
import z.zndroid.WriteLock
import z.zndroid.db.schema.ClientLoveLetterTableSchema
import z.zndroid.db.schema.EveryBlockInExistenceTableSchema
import z.zndroid.db.schema.IncomingLoveLettersTableSchema
import z.zndroid.db.schema.PagesTableSchema
import z.zndroid.db.schema.SeenServerLettersTableSchema
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.sync.owner_of_interacting_with_server.executePlan
import z.zndroid.sync.owner_of_interacting_with_server.menuTickFlow
import z.zndroid.sync.owner_of_interacting_with_server.persistNeedsReconcile
import z.zndroid.sync.owner_of_interacting_with_server.setNeedsReconcileInMemory

private const val TAG = "Importer"

/**
 * Tables wiped before an import writes. Order matters: children first.
 * Matches Recovery.LOCAL_DATA_TABLES plus incoming_love_letters (staging
 * rows for a server push against the *old* lineage must not survive the
 * rebuild — they would be applied to the new lineage on next sync).
 */
private val WIPE_TABLES = listOf(
    IncomingLoveLettersTableSchema.TABLE_NAME,
    EveryBlockInExistenceTableSchema.TABLE_NAME,
    ClientLoveLetterTableSchema.TABLE_NAME,
    SeenServerLettersTableSchema.TABLE_NAME,
    PagesTableSchema.TABLE_NAME,
)

sealed class ImportOutcome {
    data class Success(val pageCount: Int) : ImportOutcome()
    data class ParseFailure(val reason: String) : ImportOutcome()
    data class Failed(val reason: String) : ImportOutcome()
    object PagesOpen : ImportOutcome()
}

/**
 * Replace all local pages with the parsed file. One transaction: the wipe,
 * every page rebuild, and the persisted needs_reconcile flag either all
 * land or all roll back. The in-memory flag is flipped only after the
 * transaction commits, so syncMayRun() stays true during the write and no
 * letter-apply path can run mid-import (the WriteLock already holds off
 * send/receive).
 *
 * Lineage: each rebuilt page is a fresh yrs doc from frozen blocks, so it is
 * a new lineage even when the text matches. That is exactly why the import
 * ends gated in NeedsReconcile — the user must reconcile back. See
 * docs/sync_and_drift.md "Lineage".
 */
suspend fun importLocalData(bytes: ByteArray): ImportOutcome {
    if (OpenPageRegistry.openPageIds().isNotEmpty()) return ImportOutcome.PagesOpen

    val parsed = when (val r = readExportJson(bytes)) {
        is ParseResult.Bad -> return ImportOutcome.ParseFailure(r.reason)
        is ParseResult.Ok -> r.file
    }

    if (parsed.pages.isEmpty()) return ImportOutcome.Failed("file has no pages")

    try {
        WriteLock.withLock {
            DbManager.withTransaction {
                // Flag FIRST inside the transaction. A failed write below
                // rolls it back with everything else.
                persistNeedsReconcile(true)
                for (t in WIPE_TABLES) wipeTable(t)

                val userId = StorageAccess.getUserId()
                if (userId.isEmpty()) throw IllegalStateException("USER_ID is empty; cannot rebuild pages")
                val now = System.currentTimeMillis().toString()
                for (page in parsed.pages) {
                    rebuildPage(page, userId, now)
                }
            }.getOrThrow()
        }
    } catch (e: Exception) {
        Log.e(TAG, "import failed: ${e.message ?: e}", e)
        return ImportOutcome.Failed(e.message ?: e.toString())
    }

    // Only after the transaction committed. This is the sync gate that keeps
    // the new lineage isolated from the server's.
    setNeedsReconcileInMemory(true)
    menuTickFlow.update { it + 1 }
    return ImportOutcome.Success(parsed.pages.size)
}

private suspend fun rebuildPage(page: ExportPage, userId: String, now: String) {
    val frozen = FreezeDocInput(
        pageId = page.pageId,
        userId = userId,
        time = now,
        blocks = page.blocks.map { FrozenBlock(it.blockId, it.content, it.meta) },
    )
    val boss = freezeDoc(frozen)
    val snapshot = try {
        boss.snapshot()
    } finally {
        runCatching { boss.destroy() }
    }
    // Same builder the bootstrap (startOverFreshGuard) path uses on CreateNewPage.
    // Produces a MergePlan that executePlan can write without touching
    // client_love_letter.
    val plan = buildMergeNewPage(page.pageId, page.isMainMenuPage, snapshot, userId, now)
    executePlan(plan)
}

/** Must run inside the import transaction. Mirrors Recovery.wipeTable. */
private suspend fun wipeTable(table: String) {
    val rows = DbManager.getData(
        GetDataIn(table, SelectArguments.Single(SelectArgument.All), listOf("id"))
    ).getOrThrow().rows
    for (row in rows) {
        val id = (row.cols.firstOrNull() as? Col.Integer)?.v1?.toString() ?: continue
        DbManager.deleteRow(DeleteRowIn(table, id)).getOrThrow()
    }
}

/**
 * Read or write a SAF Uri. Kept here so the composable stays free of I/O.
 * The picker (ActivityResultContracts) lives in the composable; this just
 * takes whatever Uri it produced.
 */
suspend fun readUri(context: android.content.Context, uri: Uri): ByteArray =
    withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("could not open $uri for reading")
    }

suspend fun writeUri(context: android.content.Context, uri: Uri, bytes: ByteArray) {
    withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: throw IllegalStateException("could not open $uri for writing")
    }
}
