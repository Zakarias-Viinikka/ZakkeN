package z.zndroid.importexport

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON format for local export/import. Android-only invention: web's export
 * is a zip on the server's disk with one JSON file per page; Android's is a
 * single JSON file saved via SAF, no server involved.
 *
 * The format is deliberately small and lossless for what matters:
 *  - pageId: stable identity. Import reuses it.
 *  - isMainMenuPage: what web's export currently drops. Android writes it.
 *  - blocks: ordered, block_id kept so wikilinks stay pointing at the same
 *    block. frac_position is NOT stored — the rebuild produces fresh fracs
 *    from file order (see docs/sync_and_drift.md "freeze_doc").
 *
 * Version 1 is the only version today. Corrupt / wrong-version files are
 * reported as an error, never guessed at.
 */
internal const val FORMAT_VERSION = 1

internal data class ExportBlock(
    val blockId: String,
    val content: String,
    val meta: String,
)

internal data class ExportPage(
    val pageId: String,
    val title: String,
    val isMainMenuPage: Boolean,
    val blocks: List<ExportBlock>,
) {
    // Title block is stored first in `blocks`, its content feeds `title` too for
    // quick file browsing / debugging. Keeps the file readable without a decoder.
}

internal data class ExportFile(
    val version: Int,
    val exportedAtEpochMillis: Long,
    val pages: List<ExportPage>,
)

internal fun writeExportJson(file: ExportFile): ByteArray {
    val root = JSONObject()
    root.put("format_version", file.version)
    root.put("exported_at", file.exportedAtEpochMillis)
    val pages = JSONArray()
    for (p in file.pages) {
        val page = JSONObject()
        page.put("page_id", p.pageId)
        page.put("title", p.title)
        page.put("is_main_menu_page", p.isMainMenuPage)
        val blocks = JSONArray()
        for (b in p.blocks) {
            val block = JSONObject()
            block.put("block_id", b.blockId)
            block.put("content", b.content)
            block.put("meta", b.meta)
            blocks.put(block)
        }
        page.put("blocks", blocks)
        pages.put(page)
    }
    root.put("pages", pages)
    return root.toString().toByteArray(Charsets.UTF_8)
}

internal sealed class ParseResult {
    data class Ok(val file: ExportFile) : ParseResult()
    data class Bad(val reason: String) : ParseResult()
}

internal fun readExportJson(bytes: ByteArray): ParseResult {
    val text = try {
        String(bytes, Charsets.UTF_8)
    } catch (e: Exception) {
        return ParseResult.Bad("file is not valid UTF-8: ${e.message ?: e}")
    }
    val root = try {
        JSONObject(text)
    } catch (e: Exception) {
        return ParseResult.Bad("file is not JSON: ${e.message ?: e}")
    }
    val version = root.optInt("format_version", -1)
    if (version != FORMAT_VERSION) {
        return ParseResult.Bad(
            "unsupported format_version $version (this build reads $FORMAT_VERSION)"
        )
    }
    val exportedAt = root.optLong("exported_at", 0L)
    val pagesArr = root.optJSONArray("pages")
        ?: return ParseResult.Bad("missing 'pages' array")

    val pages = ArrayList<ExportPage>(pagesArr.length())
    for (i in 0 until pagesArr.length()) {
        val pageObj = pagesArr.optJSONObject(i)
            ?: return ParseResult.Bad("pages[$i] is not an object")
        val pageId = pageObj.optString("page_id", "")
        if (pageId.isBlank()) return ParseResult.Bad("pages[$i] has blank page_id")
        val title = pageObj.optString("title", "")
        val isMainMenuPage = pageObj.optBoolean("is_main_menu_page", true)
        val blocksArr = pageObj.optJSONArray("blocks")
            ?: return ParseResult.Bad("pages[$i] has no 'blocks' array")
        val blocks = ArrayList<ExportBlock>(blocksArr.length())
        for (j in 0 until blocksArr.length()) {
            val bObj = blocksArr.optJSONObject(j)
                ?: return ParseResult.Bad("pages[$i].blocks[$j] is not an object")
            val blockId = bObj.optString("block_id", "")
            if (blockId.isBlank()) return ParseResult.Bad("pages[$i].blocks[$j] has blank block_id")
            val content = bObj.optString("content", "")
            val meta = bObj.optString("meta", "")
            blocks.add(ExportBlock(blockId, content, meta))
        }
        if (blocks.isEmpty()) return ParseResult.Bad("pages[$i] has no blocks")
        pages.add(ExportPage(pageId, title, isMainMenuPage, blocks))
    }
    return ParseResult.Ok(ExportFile(version, exportedAt, pages))
}
