# actions - file guide
Checked 2026-12-20.

Public write entry points. Each takes WriteLock, one DbManager.withTransaction, one committed write (see executor/Operations.kt), then kicks the sender.

- PageActions.kt: createNewPage(name, isMainMenuPage = true): Result<String> (returns new page id), renamePage, editTitle, changeMainMenuStatus, disablePage, enablePage.
- MoveBlock.kt: moveBlockToAnotherPage. Flushes open sessions of both pages first.
- Kick.kt: kickSend(), the wakeup channel for SendLoop.

Entry points: PageActions.kt (page writes), MoveBlock.kt (cross-page moves).
