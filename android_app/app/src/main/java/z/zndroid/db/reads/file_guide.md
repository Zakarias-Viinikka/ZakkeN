# db/reads - file guide
Checked 2026-12-20.

Descriptor-based queries over the mirror tables. The main read API; not every read in the app is here yet (see MISSING_AND_STALE.md).

- Reads.kt: getPageBlob, isMainMenuPage, getPageIsDisabled, isPageDisabled, getBlocksForPageOrdered, getMenuPages, getDisabledPages, plus the row types BlockMirrorRow, MenuPageRow, DisabledPageRow.
- package-info.kt: one-line pointer.

Entry points: Reads.kt.
