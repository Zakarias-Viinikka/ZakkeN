package z.zndroid.db.migrations

import com.z_db.android_mascot.LiveForever
import rustlib.my_yrs_lib.YrsActivePages
import uniffi.protocol.*
import z.zndroid.db.migrations.schemas.FrozenTable
import z.zndroid.db.migrations.schemas.Version0
import z.zndroid.db.migrations.schemas.Version1
import z.zndroid.db.migrations.schemas.Version2
import z.zndroid.db.migrations.schemas.Version3
import z.zndroid.db.migrations.schemas.Version4
import z.zndroid.db.migrations.schemas.Version5
import z.zndroid.db.migrations.schemas.Version6
import z.zndroid.db.migrations.schemas.Version7
import z.zndroid.db.migrations.schemas.Version8
import z.zndroid.protocol.SafeRowMapper

/**
 * The old pages.page_status blob held a yrs YrsActivePages document; the new
 * column stores the inverted answer as text. An empty blob means the page was
 * never disabled.
 */
private fun pageIsDisabledText(blob: ByteArray, pageId: String): String {
    if (blob.isEmpty()) return "false"
    val active = YrsActivePages(blob)
    return try {
        if (active.isPageActive(pageId)) "false" else "true"
    } finally {
        active.destroy()
    }
}

enum class SchemaVersion(val version: Int) {
    V0(0) {
        override fun bootstrap(db: LiveForever) {
            db.createTable(CreateTableIn("key_value_storage", Version0.keyValueStorageColumns()))
            db.createTable(CreateTableIn("pages", Version0.pagesColumns()))
            db.createTable(CreateTableIn("uncommitted_diffs", Version0.uncommittedDiffsColumns()))
            db.createForeignTable(CreateForeignTableIn("backlinks", Version0.backlinksColumns(), Version0.getForeignDefBacklinks()))
            db.createForeignTable(CreateForeignTableIn("every_block_in_existence", Version0.everyBlockInExistenceColumns(), Version0.getForeignDefEveryBlockInExistence()))
        }

        override fun updateOnce(db: LiveForever): SchemaVersion {
            db.copyTable(CopyTableIn("uncommitted_diffs", "client_love_letter"))
            db.dropTable(DropTableIn("uncommitted_diffs"))

            db.addColumn(AddColumnIn("every_block_in_existence", ColumnDef("is_part_of_main_menu_page", "TEXT", primaryKey = false, notNull = true, unique = false, defaultValue = "false", autoincrement = false)))
            db.addColumn(AddColumnIn("every_block_in_existence", ColumnDef("page_is_disabled", "TEXT", primaryKey = false, notNull = true, unique = false, defaultValue = "false", autoincrement = false)))

            val oldKvData = db.getData(GetDataIn("key_value_storage", SelectArguments.Single(SelectArgument.XEqualY("1", "1")), emptyList()))

            db.dropTable(DropTableIn("key_value_storage"))
            db.createTable(CreateTableIn("key_value_storage", Version1.keyValueStorageColumns()))

            oldKvData.rows.forEach { oldRow ->
                val k = (oldRow.cols.getOrNull(0) as? Col.Text)?.v1
                val v = (oldRow.cols.getOrNull(1) as? Col.Text)?.v1
                if (k == null || v == null) {
                    throw IllegalStateException(
                        "V0->V1: key_value_storage row with unreadable key or value during migration"
                    )
                }
                val newRow = rustlib.client_table_blueprints.newKeyValueItem(k, v)
                val values = SafeRowMapper.mapRow(newRow, Version1.keyValueStorageColumns(), listOf("key", "value"), skipId = true)
                db.insertData(InsertDataIn("key_value_storage", values))
            }

            db.createTable(CreateTableIn("logs", Version1.logsColumns()))
            db.createTable(CreateTableIn("incoming_love_letters", Version1.incomingLoveLettersColumns()))

            return V1
        }
    },
    V1(1) {
        override fun bootstrap(db: LiveForever) {
            db.createTable(CreateTableIn("key_value_storage", Version1.keyValueStorageColumns()))
            db.createTable(CreateTableIn("pages", Version1.pagesColumns()))
            db.createTable(CreateTableIn("client_love_letter", Version1.clientLoveLetterColumns()))
            db.createTable(CreateTableIn("logs", Version1.logsColumns()))
            db.createTable(CreateTableIn("incoming_love_letters", Version1.incomingLoveLettersColumns()))
            db.createForeignTable(CreateForeignTableIn("backlinks", Version1.backlinksColumns(), Version1.getForeignDefBacklinks()))
            db.createForeignTable(CreateForeignTableIn("every_block_in_existence", Version1.everyBlockInExistenceColumns(), Version1.getForeignDefEveryBlockInExistence()))
        }

        override fun updateOnce(db: LiveForever): SchemaVersion {
            val tables = db.listTables().tableNames
            if ("client_love_letter" !in tables) {
                if ("uncommitted_diffs" in tables) {
                    db.copyTable(CopyTableIn("uncommitted_diffs", "client_love_letter"))
                    db.dropTable(DropTableIn("uncommitted_diffs"))
                } else {
                    db.createTable(CreateTableIn("client_love_letter", Version1.clientLoveLetterColumns()))
                }
            }
            return V2
        }
    },
    V2(2) {
        override fun bootstrap(db: LiveForever) {
            db.createTable(CreateTableIn("key_value_storage", Version1.keyValueStorageColumns()))
            db.createTable(CreateTableIn("pages", Version1.pagesColumns()))
            db.createTable(CreateTableIn("client_love_letter", Version1.clientLoveLetterColumns()))
            db.createTable(CreateTableIn("logs", Version1.logsColumns()))
            db.createTable(CreateTableIn("incoming_love_letters", Version1.incomingLoveLettersColumns()))
            db.createForeignTable(CreateForeignTableIn("backlinks", Version1.backlinksColumns(), Version1.getForeignDefBacklinks()))
            db.createForeignTable(CreateForeignTableIn("every_block_in_existence", Version2.everyBlockInExistenceColumns(), Version2.getForeignDefEveryBlockInExistence()))
        }

        override fun updateOnce(db: LiveForever): SchemaVersion {
            db.dropTable(DropTableIn("every_block_in_existence"))
            db.createForeignTable(CreateForeignTableIn("every_block_in_existence", Version2.everyBlockInExistenceColumns(), Version2.getForeignDefEveryBlockInExistence()))
            return V3
        }
    },
    V3(3) {
        override fun bootstrap(db: LiveForever) {
            createSnapshotTables(db, Version3.tables)
        }

        override val snapshotTables: List<FrozenTable> get() = Version3.tables

        override fun updateOnce(db: LiveForever): SchemaVersion {
            // V3 -> V4: add seen_server_letters. Simple additive table;
            // no FK, no existing rows to migrate.
            val newTable = Version4.tables.firstOrNull { it.name == "seen_server_letters" }
                ?: throw IllegalStateException(
                    "V3->V4: Version4.tables is missing seen_server_letters"
                )
            db.createTable(CreateTableIn(newTable.name, newTable.columns))
            return V4
        }
    },
    V4(4) {
        override fun bootstrap(db: LiveForever) {
            createSnapshotTables(db, Version4.tables)
        }

        override val snapshotTables: List<FrozenTable> get() = Version4.tables

        override fun updateOnce(db: LiveForever): SchemaVersion {
            // V4 -> V5: the web removed the backlinks CRDT table (web commit
            // 8ae8ab9b) and Android follows. Drop the physical table so
            // existing dev DBs clean up after themselves; Version4.tables
            // stays as a frozen historical record of what V4 created.
            try {
                db.dropTable(DropTableIn("backlinks"))
            } catch (_: Exception) {
                // Table already gone; nothing to do.
            }
            return V5
        }
    },
    V5(5) {
        override fun bootstrap(db: LiveForever) {
            createSnapshotTables(db, Version5.tables)
        }
        override val snapshotTables: List<FrozenTable> get() = Version5.tables

        /**
         * V5 -> V6: pages.page_status (BLOB, a yrs YrsActivePages doc) becomes
         * pages.page_is_disabled (TEXT). Mirrors web's
         * web_migrations/schemas/version3.rs, which did the same swap the other
         * way: work out every value first, write the text into the old column
         * (sqlite does not enforce its declared Blob type), then rename the
         * column in place so the rows survive and it keeps index 3.
         */
        override fun updateOnce(db: LiveForever): SchemaVersion {
            val columns = listOf("page_id", "page_status")
            val old = db.getData(GetDataIn(
                "pages",
                SelectArguments.Single(SelectArgument.All),
                columns
            ))

            val converted = ArrayList<Pair<String, String>>()
            for (row in old.rows) {
                val pageId = (row.cols.getOrNull(0) as? Col.Text)?.v1
                    ?: throw IllegalStateException(
                        "V5->V6: a pages row has no readable page_id"
                    )
                when (val status = row.cols.getOrNull(1)) {
                    null -> throw IllegalStateException(
                        "V5->V6: page $pageId has no page_status column"
                    )
                    // Already text: an earlier pass converted this row.
                    is Col.Text -> Unit
                    is Col.Blob -> converted.add(pageId to pageIsDisabledText(status.v1, pageId))
                    else -> throw IllegalStateException(
                        "V5->V6: page $pageId has an unreadable page_status column: $status"
                    )
                }
            }

            for ((pageId, text) in converted) {
                db.editColInRowWhere(EditColInRowWhereIn(
                    tableName = "pages",
                    whereClause = SelectArguments.Single(
                        SelectArgument.XEqualY("page_id", pageId)
                    ),
                    column = "page_status",
                    newValue = Col.Text(text)
                ))
            }

            val newColumn = Version6.tables
                .firstOrNull { it.name == "pages" }
                ?.columns
                ?.firstOrNull { it.name == "page_is_disabled" }
                ?: throw IllegalStateException(
                    "V5->V6: Version6.tables has no pages.page_is_disabled column"
                )
            db.fundamentallyEditExistingCol(FundamentallyEditExistingColIn(
                tableName = "pages",
                columnName = "page_status",
                newColumn = newColumn,
                source = ColumnSource.SameName
            ))
            return V6
        }
    },
    V6(6) {
        override fun bootstrap(db: LiveForever) {
            createSnapshotTables(db, Version6.tables)
        }
        override val snapshotTables: List<FrozenTable> get() = Version6.tables

        /**
         * V6 -> V7: every_block_in_existence gains a `meta` column at the end
         * (TEXT, NOT NULL, default `''`). Mirrors web's version4.rs, where the
         * column holds one JSON string per block. add_column refuses a NOT NULL
         * column without a default, so the default is the SQL empty-string
         * literal `''` (the quoted form, as web's migration passes it).
         */
        override fun updateOnce(db: LiveForever): SchemaVersion {
            db.addColumn(AddColumnIn("every_block_in_existence", ColumnDef("meta", "TEXT", primaryKey = false, notNull = true, unique = false, defaultValue = "''", autoincrement = false)))
            return V7
        }
    },
    V7(7) {
        override fun bootstrap(db: LiveForever) {
            createSnapshotTables(db, Version7.tables)
        }
        override val snapshotTables: List<FrozenTable> get() = Version7.tables

        /**
         * V7 -> V8: pages gains `vec_embed` at the end (BLOB, NOT NULL), the
         * page's embedding bytes, derived data written by the on-device embed
         * library. add_column refuses a NOT NULL column without a default, so
         * existing rows get the empty blob literal X'' (an empty vec_embed
         * means "not embedded yet").
         */
        override fun updateOnce(db: LiveForever): SchemaVersion {
            db.addColumn(AddColumnIn("pages", ColumnDef("vec_embed", "BLOB", primaryKey = false, notNull = true, unique = false, defaultValue = "X''", autoincrement = false)))
            return V8
        }
    },
    V8(8) {
        override fun bootstrap(db: LiveForever) {
            createSnapshotTables(db, Version8.tables)
        }
        override val snapshotTables: List<FrozenTable> get() = Version8.tables
        override fun updateOnce(db: LiveForever): SchemaVersion = this
    };

    abstract fun bootstrap(db: LiveForever)
    abstract fun updateOnce(db: LiveForever): SchemaVersion

    /**
     * The tables this version's bootstrap creates, as a frozen snapshot.
     * Non-null only for versions whose bootstrap goes through a
     * `Version<N>.tables`. Used by the device-side drift check.
     */
    open val snapshotTables: List<FrozenTable>? get() = null

    companion object {
        val LATEST = V8

        fun fromInt(version: Int): SchemaVersion {
            return values().find { it.version == version }
                ?: throw IllegalArgumentException("Unknown schema version: $version")
        }

        /**
         * Device-side backstop for the host-side schema_drift_detector.
         * Compares the live Rust blueprints (loaded from the shipped
         * arm64 .so) against the LATEST frozen snapshot. Names the table
         * and first differing column on failure, rather than dumping two
         * lists.
         *
         * Skips only when the native libs can't load (host JVM tests).
         */
        fun assertLatestMatchesBlueprints() {
            val snapshot = LATEST.snapshotTables ?: return
            val liveColumns: Map<String, List<ColumnDef>>
            val liveFks: Map<String, List<ForeignKeyDef>>
            try {
                liveColumns = mapOf(
                    "pages" to rustlib.client_table_blueprints.newTablePages(),
                    "every_block_in_existence" to rustlib.client_table_blueprints.newTableEveryBlockInExistence(),
                    "client_love_letter" to rustlib.client_table_blueprints.newTableClientLoveLetter(),
                    "key_value_storage" to rustlib.client_table_blueprints.newTableKeyValueStorage(),
                    "incoming_love_letters" to rustlib.client_table_blueprints.newTableIncomingLoveLetters(),
                    "logs" to rustlib.client_table_blueprints.newTableLogs(),
                    "seen_server_letters" to rustlib.client_table_blueprints.newTableSeenServerLetters(),
                )
                liveFks = mapOf(
                    "every_block_in_existence" to rustlib.client_table_blueprints.getForeignDefEveryBlockInExistence(),
                )
            } catch (e: UnsatisfiedLinkError) {
                return
            } catch (e: NoClassDefFoundError) {
                return
            }

            for (table in snapshot) {
                val liveCols = liveColumns[table.name]
                    ?: throw IllegalStateException(
                        "assertLatestMatchesBlueprints: no live blueprint for '${table.name}'. " +
                        "Add it to the fetch map in SchemaVersion.assertLatestMatchesBlueprints."
                    )
                compareTableColumns(table.name, liveCols, table.columns)
                val liveFkList = liveFks[table.name] ?: emptyList()
                compareTableFks(table.name, liveFkList, table.foreignKeys)
            }
        }

        private fun createSnapshotTables(db: LiveForever, tables: List<FrozenTable>) {
            for (t in tables) {
                if (t.foreignKeys.isEmpty()) {
                    db.createTable(CreateTableIn(t.name, t.columns))
                } else {
                    db.createForeignTable(CreateForeignTableIn(t.name, t.columns, t.foreignKeys))
                }
            }
        }

        private fun compareTableColumns(name: String, live: List<ColumnDef>, frozen: List<ColumnDef>) {
            val liveByName = live.associateBy { it.name }
            val frozenByName = frozen.associateBy { it.name }

            for (fc in frozen) {
                val lc = liveByName[fc.name]
                    ?: throw SchemaMismatchException(
                        "table '$name' column '${fc.name}': removed in Rust (frozen V${LATEST.version} expects it)"
                    )
                if (lc.columnType != fc.columnType) {
                    throw SchemaMismatchException(
                        "table '$name' column '${fc.name}': type changed. Frozen='${fc.columnType}' Rust='${lc.columnType}'"
                    )
                }
                if (lc.primaryKey != fc.primaryKey) {
                    throw SchemaMismatchException(
                        "table '$name' column '${fc.name}': primaryKey changed. Frozen=${fc.primaryKey} Rust=${lc.primaryKey}"
                    )
                }
                if (lc.notNull != fc.notNull) {
                    throw SchemaMismatchException(
                        "table '$name' column '${fc.name}': notNull changed. Frozen=${fc.notNull} Rust=${lc.notNull}"
                    )
                }
                if (lc.unique != fc.unique) {
                    throw SchemaMismatchException(
                        "table '$name' column '${fc.name}': unique changed. Frozen=${fc.unique} Rust=${lc.unique}"
                    )
                }
                if (lc.defaultValue != fc.defaultValue) {
                    throw SchemaMismatchException(
                        "table '$name' column '${fc.name}': default changed. Frozen='${fc.defaultValue}' Rust='${lc.defaultValue}'"
                    )
                }
                if (lc.autoincrement != fc.autoincrement) {
                    throw SchemaMismatchException(
                        "table '$name' column '${fc.name}': autoincrement changed. Frozen=${fc.autoincrement} Rust=${lc.autoincrement}"
                    )
                }
            }

            for (lc in live) {
                if (lc.name !in frozenByName) {
                    throw SchemaMismatchException(
                        "table '$name' column '${lc.name}': added in Rust, not in frozen V${LATEST.version}"
                    )
                }
            }

            val liveOrder = live.map { it.name }
            val frozenOrder = frozen.map { it.name }
            if (liveOrder != frozenOrder) {
                throw SchemaMismatchException(
                    "table '$name': column order changed. Frozen=$frozenOrder Rust=$liveOrder"
                )
            }
        }

        private fun compareTableFks(name: String, live: List<ForeignKeyDef>, frozen: List<ForeignKeyDef>) {
            if (live.size != frozen.size) {
                throw SchemaMismatchException(
                    "table '$name': foreign key count changed. Frozen=${frozen.size} Rust=${live.size}"
                )
            }
            for (i in live.indices) {
                val l = live[i]
                val f = frozen[i]
                if (l.columnName != f.columnName ||
                    l.referencedTableName != f.referencedTableName ||
                    l.referencedColumnName != f.referencedColumnName
                ) {
                    throw SchemaMismatchException(
                        "table '$name': FK[$i] changed. " +
                        "Frozen=(${f.columnName}->${f.referencedTableName}.${f.referencedColumnName}) " +
                        "Rust=(${l.columnName}->${l.referencedTableName}.${l.referencedColumnName})"
                    )
                }
            }
        }
    }

    class SchemaMismatchException(message: String) : Exception(message)
}