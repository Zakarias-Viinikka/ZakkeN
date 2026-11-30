package z.zndroid.importexport

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rustlib.my_yrs_lib.docFromSnapshot
import rustlib.my_yrs_lib.freezeDocBuilder
import uniffi.protocol.GetDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import z.zndroid.DbManager
import z.zndroid.Storage.StorageAccess
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getPageBlob
import z.zndroid.db.schema.PagesTableSchema

private const val TAG = "Exporter"

/**
 * Walk every page in the local db and produce an [ExportFile].
 *
 * Mirrors web's exp_and_import.rs "read every page, decode the blob, dump the
 * blocks" but with two Android-fixes applied up front:
 *  - Disabled pages are skipped (web's export currently includes them; the
 *    plan doc calls that a bug).
 *  - is_main_menu_page is written (web's export does not, and its import has
 *    to hardcode true as a result).
 *
 * No network. No WriteLock: this is a pure read, and a batch that lands
 * mid-export only means one of two neighbouring blobs, each internally
 * consistent.
 */
suspend fun exportLocalData(): Result<ByteArray> = runCatching {
    withContext(Dispatchers.IO) {
        val pages = readPagesForExport().filter { !it.isDisabled }
        val userId = StorageAccess.getUserId()
        val now = System.currentTimeMillis().toString()
        val exported = pages.map { p -> readPageForExport(p, userId, now) }
        writeExportJson(
            ExportFile(
                version = FORMAT_VERSION,
                exportedAtEpochMillis = System.currentTimeMillis(),
                pages = exported,
            )
        )
    }
}

private data class PageRowForExport(
    val pageId: String,
    val isMainMenuPage: Boolean,
    val isDisabled: Boolean,
)

private suspend fun readPagesForExport(): List<PageRowForExport> {
    val columns = listOf(
        PagesTableSchema.pageId.name,
        PagesTableSchema.isMainMenuPage.name,
        PagesTableSchema.pageIsDisabled.name,
    )
    val rows = DbManager.getData(GetDataIn(
        PagesTableSchema.TABLE_NAME,
        SelectArguments.Single(SelectArgument.All),
        columns
    )).getOrThrow().rows
    val out = ArrayList<PageRowForExport>(rows.size)
    for (row in rows) {
        val pageId = PagesTableSchema.pageId.unwrap(row.cols[0])
        val isMain = PagesTableSchema.isMainMenuPage.unwrap(row.cols[1]) == "true"
        val disabled = PagesTableSchema.pageIsDisabled.unwrap(row.cols[2]) == "true"
        out.add(PageRowForExport(pageId, isMain, disabled))
    }
    return out
}

private suspend fun readPageForExport(
    row: PageRowForExport,
    userId: String,
    now: String,
): ExportPage {
    val blob = getPageBlob(row.pageId).getOrThrow()
    val boss = docFromSnapshot(blob, userId, row.pageId, now)
    try {
        val frozen = freezeDocBuilder(boss)
        val ordered = getBlocksForPageOrdered(row.pageId).getOrThrow()
        // freeze_doc_builder returns blocks in yrs order, which is what web's
        // export uses for frac_index. Use that order directly; the mirror
        // query is only used to find the title for readability.
        val titleBlock = ordered.firstOrNull { it.isTitle }
        val titleText = titleBlock?.content ?: ""
        val blocks = frozen.blocks.map { ExportBlock(it.blockId, it.content, it.meta) }
        return ExportPage(
            pageId = row.pageId,
            title = titleText,
            isMainMenuPage = row.isMainMenuPage,
            blocks = blocks,
        )
    } catch (e: Exception) {
        Log.e(TAG, "readPageForExport(${row.pageId}): ${e.message ?: e}", e)
        throw e
    } finally {
        runCatching { boss.destroy() }
    }
}
