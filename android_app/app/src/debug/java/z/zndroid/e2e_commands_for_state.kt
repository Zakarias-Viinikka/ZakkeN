package z.zndroid

import org.json.JSONArray
import org.json.JSONObject
import uniffi.protocol.GetDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import z.zndroid.sync.owner_of_interacting_with_server.ConnState
import z.zndroid.sync.owner_of_interacting_with_server.connState
import z.zndroid.sync.owner_of_interacting_with_server.setConnState

/**
 * Debug-only. The e2e commands that report or change app-level state rather
 * than editing a page: ping / conn_state / client_state, enter_lonewolf,
 * reset_world, outbox, the key_value_storage pair (kv), and the dev checks and
 * page-load timing. Each function answers null for a command outside its
 * group, so E2eReceiver.runCommand can try the next one.
 */

internal suspend fun e2eStateCommands(cmd: String, args: JSONObject): JSONObject? = when (cmd) {
    "ping" -> success(JSONObject().put("contract", E2eReceiver.CONTRACT).put("commands", JSONArray(E2eReceiver.COMMANDS)))

    "conn_state" -> success(JSONObject().put("state", connState.value.name))

    "client_state" -> {
        ready()
        success(
            JSONObject()
                .put("user_id", readKv("user_id") ?: "")
                .put("drift_version", readKv("client_drift_version") ?: "")
                .put("server_url", readKv("server_url") ?: "")
                .put("page_count", DbManager.getPages().getOrThrow().size)
                .put("world_reset_count", z.zndroid.sync.owner_of_interacting_with_server.worldResetTick.value)
        )
    }

    "enter_lonewolf" -> {
        val next = when (connState.value) {
            ConnState.Connected, ConnState.LoggingIn, ConnState.Lonewolf -> ConnState.Lonewolf
            else -> ConnState.LonewolfAndOffline
        }
        setConnState(next)
        success(JSONObject().put("state", next.name))
    }

    "reset_world" -> {
        val link = z.zndroid.sync.owner_of_interacting_with_server.currentLink()
            ?: throw CommandFailure("not_ready", "no server connection")
        val info = link.resetWorld()
        success(JSONObject().put("drift_version", info.driftVersion))
    }

    "outbox" -> {
        ready()
        val rows = DbManager.getData(GetDataIn(
            "client_love_letter",
            SelectArguments.Single(SelectArgument.All),
            listOf("id")
        )).getOrThrow().rows
        success(JSONObject().put("unsent_letters", rows.size))
    }

    else -> null
}

internal suspend fun e2eKvCommands(cmd: String, args: JSONObject): JSONObject? = when (cmd) {
    "kv" -> {
        ready()
        val op = requireString(args, "op")
        val key = requireString(args, "key")
        when (op) {
            "get" -> success(JSONObject().put("value", readKv(key) ?: JSONObject.NULL))
            "set" -> {
                writeKv(key, requireString(args, "value"))
                success(JSONObject())
            }
            else -> throw CommandFailure("bad_args", "kv op must be get or set, got '$op'")
        }
    }

    else -> null
}

internal suspend fun e2eDevCommands(cmd: String, args: JSONObject): JSONObject? = when (cmd) {
    // Run one in-app dev check by id (the same list Dev Tools runs), or all
    // of them when no id is given. Returns each check's status and message.
    "run_dev_check" -> {
        ready()
        val id = args.optString("id", "")
        val out = JSONArray()
        val results = if (id.isEmpty()) {
            z.zndroid.Tests.DevCheckRegistry.checks.map { z.zndroid.Tests.DevCheckRegistry.runOne(it.id) }
        } else {
            listOf(z.zndroid.Tests.DevCheckRegistry.runOne(id))
        }
        for (r in results) {
            out.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("status", r.status.name)
                    .put("message", r.message)
                    .put("detail", r.detail ?: JSONObject.NULL)
            )
        }
        success(JSONObject().put("results", out))
    }

    // The milestones of the most recent page open, measured inside the app
    // so no adb round trip sits inside the number. See PageLoadTiming.
    "page_load_timing" -> {
        val record = z.zndroid.log.PageLoadTiming.last()
            ?: throw CommandFailure("not_ready", "no page has finished loading yet")
        success(record)
    }

    else -> null
}
