package z.zndroid

import android.content.Context
import com.z_db.android_mascot.LiveForever
import uniffi.protocol.*
import rustlib.client_table_blueprints.*
import z.zndroid.Storage.StorageInitializer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import z.zndroid.protocol.SafeRowMapper
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

object DbManager {
    // Hidden database instance
    private var db: LiveForever? = null
    private val readyDeferred = CompletableDeferred<Unit>()
    
    // Serializes all database access to prevent race conditions.
    // This mirrors the 'askQueue' logic from the WASM worker implementation.
    private val dbMutex = Mutex()

    /**
     * Element to store the active database instance in the coroutine context during a transaction.
     */
    internal class DbTransactionElement(val db: LiveForever) : CoroutineContext.Element {
        companion object Key : CoroutineContext.Key<DbTransactionElement>
        override val key: CoroutineContext.Key<*> get() = Key

        val logBuffer = mutableListOf<z.zndroid.log.LogEntry>()

        fun onCommit() {
            logBuffer.clear()
        }

        fun onRollback(db: LiveForever) {
            val items = logBuffer.toList()
            logBuffer.clear()
            items.forEach { entry ->
                try {
                    val row = newLogRow(
                        timestamp = entry.timestamp,
                        level = entry.level,
                        category = entry.category,
                        source = entry.source,
                        sessionId = entry.sessionId,
                        message = entry.message
                    )
                    val values = SafeRowMapper.mapRow(
                        row = row,
                        columnDefs = newTableLogs(),
                        expectedNames = listOf("timestamp", "level", "category", "source", "session_id", "message")
                    )
                    db.insertData(InsertDataIn("logs", values))
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Suspends until the database is initialized and tables are created.
     */
    suspend fun awaitReady() = readyDeferred.await()

    /**
     * Writes a single LogEntry to the logs table in SQLite.
     */
    suspend fun writeLogEntry(entry: z.zndroid.log.LogEntry): Result<Unit> {
        return executeNative { db ->
            val row = newLogRow(
                timestamp = entry.timestamp,
                level = entry.level,
                category = entry.category,
                source = entry.source,
                sessionId = entry.sessionId,
                message = entry.message
            )
            val values = SafeRowMapper.mapRow(
                row = row,
                columnDefs = newTableLogs(),
                expectedNames = listOf("timestamp", "level", "category", "source", "session_id", "message")
            )
            db.insertData(InsertDataIn("logs", values))
        }
    }

    /**
     * Internal helper to execute database calls with safety checks and serialization.
     * Acquisition of dbMutex ensures that only one DB operation runs at a time.
     * If a transaction is active in the current coroutine context, it bypasses the mutex.
     */
    // The body runs on Dispatchers.IO. A UI caller on Main suspends here;
    // the yrs/uniffi work happens off the UI thread. Inside an open
    // transaction the coroutine context already carries a DbTransactionElement,
    // so re-entrant calls find the DB directly without touching the mutex
    // (the mutex was taken by the outermost withTransaction).
    internal suspend inline fun <T> executeNative(crossinline block: (LiveForever) -> T): Result<T> =
        withContext(Dispatchers.IO) {
            val transactionElement = coroutineContext[DbTransactionElement]
            if (transactionElement != null) {
                return@withContext try {
                    Result.success(block(transactionElement.db))
                } catch (e: Exception) {
                    val errorMessage = e.message ?: e.toString()
                    Result.failure(LocalDbError.QueryFailed(errorMessage))
                }
            }

            val currentDb = db ?: return@withContext Result.failure(LocalDbError.NotReady)
            dbMutex.withLock {
                try {
                    Result.success(block(currentDb))
                } catch (e: Exception) {
                    val errorMessage = e.message ?: e.toString()
                    Result.failure(LocalDbError.QueryFailed(errorMessage))
                }
            }
        }

    /**
     * Executes a block of database operations within a single transaction.
     * If a transaction is already active in the current coroutine context, the block
     * is executed directly within that transaction (re-entrant).
     */
    suspend fun <T> withTransaction(block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            val transactionElement = coroutineContext[DbTransactionElement]
            if (transactionElement != null) {
                return@withContext try {
                    Result.success(block())
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }

            val currentDb = db ?: return@withContext Result.failure(LocalDbError.NotReady)
            dbMutex.withLock {
            // Test-tool hook: TestTransactionReceiver may be holding an external
            // transaction open across the whole test run. In that case, run the
            // block inside it without beginning/committing a nested transaction.
            if (externalTransactionActive) {
                val routingElement = DbTransactionElement(currentDb)
                return@withLock try {
                    val result = kotlinx.coroutines.withContext(routingElement) {
                        block()
                    }
                    Result.success(result)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }

            val txElement = DbTransactionElement(currentDb)
            try {
                currentDb.beginAllOrNothing()
                val result = kotlinx.coroutines.withContext(txElement) {
                    block()
                }
                currentDb.everythingWentPerfectly()
                txElement.onCommit()
                Result.success(result)
            } catch (e: Exception) {
                try {
                    currentDb.regretEverything()
                } catch (_: Exception) {
                }
                txElement.onRollback(currentDb)
                Result.failure(e)
            }
            }
        }

    @Volatile
    private var externalTransactionActive: Boolean = false

    /**
     * Called by TestTransactionReceiver (debug only). Opens a transaction that
     * stays open until endExternalTransaction is called. The mutex is held only
     * for the duration of this call, not for the whole transaction.
     */
    suspend fun beginExternalTransaction(): Result<Unit> {
        val currentDb = db ?: return Result.failure(LocalDbError.NotReady)
        return dbMutex.withLock {
            if (externalTransactionActive) {
                return@withLock Result.failure(Exception("external transaction already active"))
            }
            try {
                currentDb.beginAllOrNothing()
                externalTransactionActive = true
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    /**
     * Called by TestTransactionReceiver (debug only). Ends the external
     * transaction opened by beginExternalTransaction.
     */
    suspend fun endExternalTransaction(commit: Boolean): Result<Unit> {
        val currentDb = db ?: return Result.failure(LocalDbError.NotReady)
        return dbMutex.withLock {
            if (!externalTransactionActive) {
                return@withLock Result.failure(Exception("no external transaction active"))
            }
            try {
                if (commit) currentDb.everythingWentPerfectly() else currentDb.regretEverything()
                externalTransactionActive = false
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    // Call this once from MainApplication (runs on background thread).
    // Sets `db` only after migrations and storage init succeed, so callers
    // that skip awaitReady() see NotReady instead of a half-migrated DB.
    // If init fails, readyDeferred completes exceptionally so callers that
    // do await it get the failure instead of hanging forever.
    suspend fun init(context: Context) {
        // Under dbMutex so a concurrent second init call cannot race past
        // the `db != null` check and open the database / run migrations
        // twice. migrate and StorageInitializer take the LiveForever
        // directly and don't call back into DbManager, so this cannot
        // deadlock against itself.
        dbMutex.withLock {
            if (db != null) return
            try {
                val dbPath = context.getDatabasePath("my_database.db").absolutePath
                val newDb = LiveForever(dbPath)
                z.zndroid.db.migrations.MigrationManager.migrate(newDb)
                StorageInitializer.create_all_these_things_if_they_dont_exist(newDb)
                db = newDb
                readyDeferred.complete(Unit)
            } catch (e: Throwable) {
                readyDeferred.completeExceptionally(e)
                throw e
            }
        }
    }

    // --- API Methods ---

    suspend fun listTables(): Result<ListTablesOut> = executeNative { it.listTables() }

    suspend fun checkTable(input: CheckTableIn): Result<CheckTableOut> = executeNative { it.checkTable(input) }

    suspend fun getData(input: GetDataIn): Result<GetDataOut> = executeNative { it.getData(input) }

    suspend fun getDataOrdered(input: GetDataOrderedIn): Result<GetDataOut> = executeNative { it.getDataOrdered(input) }

    suspend fun insertData(input: InsertDataIn): Result<Unit> = executeNative { it.insertData(input) }

    suspend fun deleteRow(input: DeleteRowIn): Result<Unit> = executeNative { it.deleteRow(input) }

    suspend fun editColInRow(input: EditColInRowIn): Result<Unit> = executeNative { it.editColInRow(input) }

    suspend fun editColInRowWhere(input: EditColInRowWhereIn): Result<Unit> =
        executeNative { it.editColInRowWhere(input) }

    suspend fun insertDataAndGetCol(input: InsertDataAndGetColIn): Result<InsertDataAndGetColOut> =
        executeNative { it.insertDataAndGetCol(input) }

    suspend fun deleteRowWhere(input: DeleteRowWhereIn): Result<Unit> =
        executeNative { it.deleteRowWhere(input) }

    suspend fun createFts5Table(input: CreateFts5TableIn): Result<Unit> =
        executeNative { it.createFts5Table(input) }

    suspend fun rebuildFts5Index(input: RebuildFts5In): Result<Unit> =
        executeNative { it.rebuildFts5Index(input) }

    suspend fun searchFts5(input: SearchFts5In): Result<GetDataOut> =
        executeNative { it.searchFts5(input) }

    /**
     * Specific helper to fetch all pages.
     */
    suspend fun getPages(): Result<List<Row>> = executeNative {
        it.getData(GetDataIn("pages", SelectArguments.Single(SelectArgument.All), emptyList())).rows
    }

    /**
     * Specific helper to fetch a single page.
     */
    suspend fun getPage(pageId: String): Result<Row> = executeNative { db ->
        val result = db.getData(GetDataIn(
            "pages",
            SelectArguments.Single(SelectArgument.XEqualY("page_id", pageId)),
            emptyList()
        ))
        result.rows.firstOrNull() ?: throw Exception("Page not found: $pageId")
    }

    /**
     * Dev-only hard delete. The nav "Delete" button calls
     * z.zndroid.actions.disablePage instead, which hides the page from
     * the menu without removing rows. Kept for scratch-page cleanup in
     * the ops checks.
     *
     * Removes every row that names this page: block mirror rows, backlinks
     * in both directions, love letters targeting the page, and the page row
     * itself. Leaves the page's blob to yrs (nothing else reads it once the
     * page row is gone).
     */
    suspend fun hardDeletePage(pageId: String): Result<Unit> = withTransaction {
        deleteRowsByColumn("every_block_in_existence", "id_of_page_i_belong_to", pageId)
        // Backlinks became a computed query 2026-11-25 (web commit 8ae8ab9b),
        // so there is no backlinks table to delete from any more.
        deleteRowsByColumn("client_love_letter", "target_id", pageId)
        deleteRowsByColumn("pages", "page_id", pageId)
    }

    private suspend fun deleteRowsByColumn(table: String, column: String, value: String) {
        val rows = DbManager.getData(GetDataIn(
            table,
            SelectArguments.Single(SelectArgument.XEqualY(column, value)),
            listOf("id")
        )).getOrThrow().rows
        for (row in rows) {
            val id = (row.cols.firstOrNull() as? Col.Integer)?.v1?.toString() ?: continue
            DbManager.deleteRow(DeleteRowIn(table, id)).getOrThrow()
        }
    }
}
