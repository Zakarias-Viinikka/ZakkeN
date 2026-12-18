package z.zndroid.Tests

import uniffi.protocol.*
import z.zndroid.db.migrations.SchemaVersion
import z.zndroid.db.migrations.MigrationManager
import com.z_db.android_mascot.LiveForever
import java.io.File

class MigrationTest : AppTest {
    override val name = "Database Schema Migrations"

    override suspend fun run(): TestResult {
        return try {
            SchemaVersion.assertLatestMatchesBlueprints()

            val freshResult = testFreshBootstrap()
            if (!freshResult.isSuccess) return freshResult

            val walkResult = testMigrationWalkFromV0()
            if (!walkResult.isSuccess) return walkResult

            val rowsResult = testWalkFromV5WithRealRows()
            if (!rowsResult.isSuccess) return rowsResult

            TestResult(
                name,
                true,
                "Migrations passed: blueprints match, fresh bootstrap reaches " +
                "v${SchemaVersion.LATEST.version}, walk from V0 reaches v${SchemaVersion.LATEST.version}, " +
                "walk from V5 with real rows reaches v${SchemaVersion.LATEST.version}."
            )
        } catch (e: SchemaVersion.SchemaMismatchException) {
            TestResult(name, false, e.message ?: "Schema blueprint mismatch detected")
        } catch (e: Throwable) {
            if (e is UnsatisfiedLinkError || e is NoClassDefFoundError) {
                return TestResult(name, true, "Skipped (Native database wrapper not available)")
            }
            TestResult(name, false, "Unexpected error in migration test suite", e.stackTraceToString())
        }
    }

    private fun testFreshBootstrap(): TestResult {
        val tempFile = File.createTempFile("migration_fresh_", ".db")
        tempFile.deleteOnExit()
        val testDb = LiveForever(tempFile.absolutePath)
        try {
            MigrationManager.migrate(testDb)
            return checkFinalState(testDb, "fresh bootstrap")
        } finally {
            try { testDb.close() } catch (_: Exception) {}
        }
    }

    /**
     * Bootstraps a DB at V0's schema (the oldest frozen snapshot), then runs
     * the migration walk and asserts the resulting schema is V3. This
     * exercises V0->V1, V1->V2, and V2->V3 in one pass against a real DB,
     * rather than only testing "there was no version row, bootstrap LATEST".
     */
    private fun testMigrationWalkFromV0(): TestResult {
        val tempFile = File.createTempFile("migration_walk_", ".db")
        tempFile.deleteOnExit()
        val testDb = LiveForever(tempFile.absolutePath)
        try {
            SchemaVersion.V0.bootstrap(testDb)
            // Seed the version row. V0's key_value_storage is (key, value)
            // without an id column, so insert directly against that shape.
            testDb.insertData(InsertDataIn(
                "key_value_storage",
                listOf(
                    ColumnValue(columnName = "key", value = Col.Text("schema_version")),
                    ColumnValue(columnName = "value", value = Col.Text("0"))
                )
            ))

            MigrationManager.migrate(testDb)
            return checkFinalState(testDb, "walk from V0")
        } finally {
            try { testDb.close() } catch (_: Exception) {}
        }
    }

    /**
     * Bootstraps a V5 DB that holds pages AND block rows pointing at them,
     * then walks it to LATEST. The V5 -> V6 step rebuilds `pages`, which is
     * the parent of `every_block_in_existence`; with foreign keys enforced
     * that used to fail with "FOREIGN KEY constraint failed" on DROP TABLE.
     * Empty tables never hit it, which is why the other walks missed it.
     */
    private fun testWalkFromV5WithRealRows(): TestResult {
        val label = "walk from V5 with rows"
        val tempFile = File.createTempFile("migration_v5_rows_", ".db")
        tempFile.deleteOnExit()
        val testDb = LiveForever(tempFile.absolutePath)
        try {
            SchemaVersion.V5.bootstrap(testDb)
            testDb.insertData(InsertDataIn(
                "key_value_storage",
                listOf(
                    ColumnValue(columnName = "key", value = Col.Text("schema_version")),
                    ColumnValue(columnName = "value", value = Col.Text("5"))
                )
            ))

            for (pageId in listOf("mig_p1", "mig_p2")) {
                testDb.insertData(InsertDataIn(
                    "pages",
                    listOf(
                        ColumnValue(columnName = "page_id", value = Col.Text(pageId)),
                        ColumnValue(columnName = "blobbed_page", value = Col.Blob(ByteArray(0))),
                        // Empty blob = never disabled, so V5 -> V6 turns it into "false".
                        ColumnValue(columnName = "page_status", value = Col.Blob(ByteArray(0))),
                        ColumnValue(columnName = "version", value = Col.Blob(ByteArray(0))),
                        ColumnValue(columnName = "is_main_menu_page", value = Col.Text("true"))
                    )
                ))
            }
            for ((pageId, blockId) in listOf("mig_p1" to "b1", "mig_p1" to "b2", "mig_p2" to "b3")) {
                testDb.insertData(InsertDataIn(
                    "every_block_in_existence",
                    listOf(
                        ColumnValue(columnName = "is_title", value = Col.Text("false")),
                        ColumnValue(columnName = "is_part_of_main_menu_page", value = Col.Text("true")),
                        ColumnValue(columnName = "content", value = Col.Text("text $blockId")),
                        ColumnValue(columnName = "my_id_as_given_by_yrs", value = Col.Text(blockId)),
                        ColumnValue(columnName = "id_of_page_i_belong_to", value = Col.Text(pageId)),
                        ColumnValue(columnName = "frac_position", value = Col.Text("a$blockId")),
                        ColumnValue(columnName = "page_is_disabled", value = Col.Text("false"))
                    )
                ))
            }

            MigrationManager.migrate(testDb)

            val finalState = checkFinalState(testDb, label)
            if (!finalState.isSuccess) return finalState

            val pages = testDb.getData(GetDataIn(
                "pages",
                SelectArguments.Single(SelectArgument.All),
                listOf("page_id", "page_is_disabled")
            )).rows
            val pageStates = pages.map { row ->
                ((row.cols.getOrNull(0) as? Col.Text)?.v1) to ((row.cols.getOrNull(1) as? Col.Text)?.v1)
            }.sortedBy { it.first }
            val expectedPages = listOf("mig_p1" to "false", "mig_p2" to "false")
            if (pageStates != expectedPages) {
                return TestResult(name, false, "$label: pages after migration were $pageStates, expected $expectedPages")
            }

            val blocks = testDb.getData(GetDataIn(
                "every_block_in_existence",
                SelectArguments.Single(SelectArgument.All),
                listOf("my_id_as_given_by_yrs", "meta")
            )).rows
            if (blocks.size != 3) {
                return TestResult(name, false, "$label: expected 3 block rows after migration, found ${blocks.size}")
            }
            return TestResult(name, true, "$label: OK")
        } finally {
            try { testDb.close() } catch (_: Exception) {}
        }
    }

    private fun checkFinalState(testDb: LiveForever, label: String): TestResult {
        val queryResult = testDb.getData(GetDataIn(
            "key_value_storage",
            SelectArguments.Single(SelectArgument.XEqualY("key", "schema_version")),
            listOf("value")
        ))
        val versionRow = queryResult.rows.firstOrNull()
            ?: return TestResult(name, false, "$label: schema_version key is missing in key_value_storage")
        val valueCol = versionRow.cols.firstOrNull() as? Col.Text
            ?: return TestResult(name, false, "$label: schema_version value is not a text column")
        val persistedVersion = valueCol.v1.toIntOrNull()
        if (persistedVersion != SchemaVersion.LATEST.version) {
            return TestResult(
                name, false,
                "$label: expected schema_version=${SchemaVersion.LATEST.version} but found $persistedVersion"
            )
        }

        // No "backlinks": the table was dropped in V5 (see Version4/V5), and
        // this list is the live schema, not a historical one.
        val expectedTables = listOf(
            "pages", "client_love_letter", "every_block_in_existence",
            "key_value_storage", "incoming_love_letters", "logs"
        )
        val tables = testDb.listTables().tableNames
        val missing = expectedTables.filter { it !in tables }
        if (missing.isNotEmpty()) {
            return TestResult(name, false, "$label: missing tables after migration: $missing")
        }
        return TestResult(name, true, "$label: OK")
    }
}