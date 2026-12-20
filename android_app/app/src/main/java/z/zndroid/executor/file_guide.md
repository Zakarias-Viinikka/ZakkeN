# executor - file guide
Checked 2026-12-20.

Kotlin side of the document operations, mirroring the Rust page_executor and table_writes.

- Operations.kt: one function per operation (insertPage, editBlock, disablePage, enablePage, addBlock, moveBlock, deleteBlock, createGroup, removeGroup, editBlockMeta, ...), each calling TableWrites for its DB statements. Called inside a transaction from actions/ and PageBatcher.
- TableWrites.kt: the low-level single-table statements (insert row, update blob, update frac, delete row, ...).

Entry points: Operations.kt. Most code outside this folder should call actions/ or PageSession, not this.
