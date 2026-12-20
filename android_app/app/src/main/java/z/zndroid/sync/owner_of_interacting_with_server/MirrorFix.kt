package z.zndroid.sync.owner_of_interacting_with_server

import rustlib.my_yrs_lib.BossOfYrs
import rustlib.my_yrs_lib.Block
import uniffi.protocol.DeleteRowWhereIn
import uniffi.protocol.JoinType
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import z.zndroid.DbManager
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.schema.EveryBlockInExistenceTableSchema
import z.zndroid.executor.deleteEveryBlockRow
import z.zndroid.executor.insertBlockRow

/** One block as it sits in the page's yrs doc. Port of web's `BlockFromYrsDoc`. */
data class BlockFromYrsDoc(
    val blockId: String,
    val content: String,
    val fracPosition: String,
    val isTitle: Boolean,
    val meta: String,
)

/** Port of web's `read_blocks_from_yrs_doc`: the doc's blocks in yrs order; the first one is the title. */
fun readBlocksFromYrsDoc(boss: BossOfYrs): List<BlockFromYrsDoc> {
    val yrsBlocks: List<Block> = boss.getEntirePage()
    return yrsBlocks.mapIndexed { idx, b ->
        BlockFromYrsDoc(
            blockId = b.idInYrs,
            content = b.text,
            fracPosition = boss.getFracPositionOfBlock(b.idInYrs),
            isTitle = idx == 0,
            meta = b.metadata,
        )
    }
}

/**
 * Port of web's `fix_if_mismatch`: if the mirror `every_block_in_existence`
 * disagrees with the page's yrs doc (after a merge from another client), the
 * page's mirror rows are rebuilt from the doc. Returns the doc's blocks either
 * way. Must run inside the transaction that wrote the page blob.
 */
suspend fun fixIfMismatch(
    pageId: String,
    isMainMenuPage: Boolean,
    boss: BossOfYrs,
): List<BlockFromYrsDoc> {
    val blocks = readBlocksFromYrsDoc(boss)
    val existing = getBlocksForPageOrdered(pageId).getOrThrow()
    val differs = blocks.size != existing.size || blocks.any { b ->
        val e = existing.firstOrNull { it.blockId == b.blockId }
        e == null || e.content != b.content || e.meta != b.meta || e.fracPosition != b.fracPosition
    }
    if (differs) {
        rebuildEveryBlockFromYrs(pageId, isMainMenuPage, blocks)
    }
    return blocks
}

private suspend fun rebuildEveryBlockFromYrs(
    pageId: String,
    isMainMenuPage: Boolean,
    blocks: List<BlockFromYrsDoc>,
) {
    DbManager.deleteRowWhere(DeleteRowWhereIn(
        tableName = EveryBlockInExistenceTableSchema.TABLE_NAME,
        arguments = SelectArguments.Single(SelectArgument.XEqualY(
            EveryBlockInExistenceTableSchema.idOfPageIBelongTo.name, pageId
        ))
    )).getOrThrow()
    for (b in blocks) {
        insertBlockRow(
            isTitle = b.isTitle,
            isPartOfMainMenuPage = isMainMenuPage,
            content = b.content,
            blockId = b.blockId,
            pageId = pageId,
            fracPosition = b.fracPosition,
            meta = b.meta
        )
    }
}
