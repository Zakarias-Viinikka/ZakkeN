# zndroid root - file guide
Checked 2026-12-20.

Only the root files whose names do not say what they are. Folders have their own file_guide.md.

- DbManager.kt: owns the LiveForever DB. init(context), withTransaction, and the DbTransactionElement coroutine element that Logger finds through the coroutine context.
- WriteLock.kt: process-wide mutex, one writer at a time. Lock order is WriteLock then DbManager. Not re-entrant.
- LocalDbError.kt: error types for DB operations.
- DbGui.kt, SchemaGui.kt, InspectTable.kt: dev-only screens for looking at the database (row browser, table schemas, one table).