package z.zndroid

import org.json.JSONObject
import uniffi.protocol.Col
import uniffi.protocol.ColumnValue
import uniffi.protocol.EditColInRowWhereIn
import uniffi.protocol.GetDataIn
import uniffi.protocol.InsertDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments

/**
 * Debug-only. The small helpers every e2e command group uses: the reply
 * envelope (success / failure), required-argument lookup, the DB ready wait
 * and the key_value_storage read/write. They are top-level internal in
 * package z.zndroid so each command group file can call them plainly.
 */

internal fun success(data: JSONObject): JSONObject =
    JSONObject().put("ok", true).put("data", data)

internal fun failure(code: String, detail: String?): JSONObject =
    JSONObject().put("ok", false).put("error", code).put("detail", detail ?: "")

internal fun requireString(args: JSONObject, name: String): String {
    val value = args.optString(name, "")
    if (value.isEmpty()) throw CommandFailure("bad_args", "missing arg '$name'")
    return value
}

internal suspend fun ready() {
    DbManager.awaitReady()
}

internal suspend fun readKv(key: String): String? {
    val rows = DbManager.getData(GetDataIn(
        "key_value_storage",
        SelectArguments.Single(SelectArgument.XEqualY("key", key)),
        listOf("value")
    )).getOrNull()?.rows ?: return null
    return (rows.firstOrNull()?.cols?.firstOrNull() as? Col.Text)?.v1
}

internal suspend fun writeKv(key: String, value: String) {
    DbManager.withTransaction {
        val existing = DbManager.getData(GetDataIn(
            "key_value_storage",
            SelectArguments.Single(SelectArgument.XEqualY("key", key)),
            emptyList()
        )).getOrThrow()
        if (existing.rows.firstOrNull() != null) {
            DbManager.editColInRowWhere(EditColInRowWhereIn(
                tableName = "key_value_storage",
                whereClause = SelectArguments.Single(SelectArgument.XEqualY("key", key)),
                column = "value",
                newValue = Col.Text(value)
            )).getOrThrow()
        } else {
            DbManager.insertData(InsertDataIn(
                "key_value_storage",
                listOf(
                    ColumnValue("key", Col.Text(key)),
                    ColumnValue("value", Col.Text(value))
                )
            )).getOrThrow()
        }
    }.getOrThrow()
}
