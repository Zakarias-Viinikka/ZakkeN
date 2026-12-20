package z.zndroid.importexport

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import rustlib.data_builder_for_operations_that_need_to_be_correct.createPageFromReceivedSnapshot
import rustlib.my_yrs_lib.FreezeDocInput
import rustlib.my_yrs_lib.FrozenBlock
import rustlib.my_yrs_lib.freezeDoc
import rustlib.server_link.ImportedPageInfo
import rustlib.server_link.ServerLink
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
import z.zndroid.executor.createPageFromReceivedSnapshotRequiresDbActions
import z.zndroid.sync.owner_of_interacting_with_server.menuTickFlow
import z.zndroid.sync.owner_of_interacting_with_server.persistNeedsReconcile
import z.zndroid.sync.owner_of_interacting_with_server.setNeedsReconcileInMemory

private const val TAG = "Importer"

/** Pages asked for per ImportPages request. Same batch size web uses. */
private const val PAGES_PER_REQUEST: UInt = 50u

/**
 * Tables wiped before an import writes. Order matters: children first.
 * Matches web's import (pages, blocks, outbox, seen letters) plus
 * incoming_love_letters (staging rows for a server push against the *old*
 * lineage must not survive the rebuild — they would be applied to the new
 * lineage on next sync).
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
    data class Failed(val reason: String) : ImportOutcome()
    object PagesOpen : ImportOutcome()
}

/**
 * Mirror of web's import_pages_from_export_zip. The export zip lives on
 * the server, so the pages are read from it batch by batch while the
 * local synced tables are wiped and each page rebuilt in one transaction:
 * a failed request midway rolls everything back. After the commit the app
 * is gated in NeedsReconcile until the user reconciles back, because each
 * rebuilt page is a fresh yrs doc (a new lineage) even when the text
 * matches. See docs/sync_and_drift.md "Lineage".
 */
suspend fun importPagesFromExportZip(link: ServerLink, zipPath: String): ImportOutcome {
    if (OpenPageRegistry.openPageIds().isNotEmpty()) return ImportOutcome.PagesOpen

    try {
        val pageCount = WriteLock.withLock {
            DbManager.withTransaction {
                // Flag FIRST inside the transaction. A failed write below
                // rolls it back with everything else.
                persistNeedsReconcile(true)
                for (t in WIPE_TABLES) wipeTable(t)

                val userId = StorageAccess.getUserId()
                if (userId.isEmpty()) throw IllegalStateException("USER_ID is empty; cannot rebuild pages")
                val now = System.currentTimeMillis().toString()
                var count = 0
                var afterPageId: String? = null
                while (true) {
                    val reply = link.importPages(zipPath, afterPageId, PAGES_PER_REQUEST)
                    val lastPageId = reply.pages.lastOrNull()?.pageId ?: break
                    for (page in reply.pages) {
                        rebuildPage(page, userId, now)
                        count++
                    }
                    if (!reply.hasMore) break
                    afterPageId = lastPageId
                }
                count
            }.getOrThrow()
        }

        // Only after the transaction committed. This is the sync gate that keeps
        // the new lineage isolated from the server's.
        setNeedsReconcileInMemory(true)
        menuTickFlow.update { it + 1 }
        return ImportOutcome.Success(pageCount)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "import failed: ${e.message ?: e}", e)
        return ImportOutcome.Failed(e.message ?: e.toString())
    }
}

/**
 * Rebuild one imported page as a fresh yrs doc from its blocks (in
 * frac_index order), then write it with the same received-snapshot builder
 * and executor the bootstrap path uses (mirror of web's
 * `apply_one_imported_page`). The export does not carry a usable main-menu
 * flag, so every imported page is treated as one, same as web.
 */
private suspend fun rebuildPage(page: ImportedPageInfo, userId: String, now: String) {
    val ordered = page.blocks.sortedBy { it.fracIndex }
    val frozen = FreezeDocInput(
        pageId = page.pageId,
        userId = userId,
        time = now,
        blocks = ordered.map { FrozenBlock(it.blockId, it.content, it.metadata) },
    )
    val boss = freezeDoc(frozen)
    val snapshot = try {
        boss.snapshot()
    } finally {
        runCatching { boss.destroy() }
    }
    val ctx = createPageFromReceivedSnapshot(page.pageId, true, snapshot, userId, now)
    createPageFromReceivedSnapshotRequiresDbActions(ctx).getOrThrow()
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