package z.zndroid

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import z.zndroid.actions.createNewPage
import z.zndroid.actions.renamePage
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getMenuPages
import z.zndroid.db.reads.getPageIsDisabled
import z.zndroid.e2e_actions.E2eEditorCommands

/**
 * Debug-only. The e2e commands about pages and navigation: the menu list and
 * its pages, creating / renaming / disabling pages, waiting for titles to
 * appear, blocks of a page, and the nav bridge (nav_state, open_page,
 * go_back). Each function handles its own group's command names and answers
 * null for anything else, so E2eReceiver.runCommand can try the next group.
 */

internal suspend fun e2ePageCommands(cmd: String, args: JSONObject): JSONObject? {
    return when (cmd) {
    "create_page" -> {
        ready()
        val title = requireString(args, "title")
        val beforeIds = getMenuPages().getOrThrow().map { it.pageId }.toSet()
        createNewPage(title).getOrThrow()
        val afterPages = getMenuPages().getOrThrow()
        val matches = afterPages.filter { it.title == title && it.pageId !in beforeIds }
        if (matches.size != 1) {
            throw CommandFailure("internal", "Expected 1 new page with title '$title', found ${matches.size}: ${matches.map { it.title }}")
        }
        success(JSONObject().put("page_id", matches[0].pageId))
    }

    "rename_page" -> {
        ready()
        val pageId = requireString(args, "page_id")
        val title = requireString(args, "title")
        renamePage(pageId, title).getOrThrow()
        success(JSONObject())
    }

    // The same two functions the menu's eye and the Disabled Pages eye call,
    // so a test drives the app's own entry points instead of the tables.
    "disable_page" -> {
        ready()
        val pageId = requireString(args, "page_id")
        z.zndroid.actions.disablePage(pageId).getOrThrow()
        success(JSONObject().put("page_id", pageId).put("disabled", true))
    }

    "enable_page" -> {
        ready()
        val pageId = requireString(args, "page_id")
        z.zndroid.actions.enablePage(pageId).getOrThrow()
        success(JSONObject().put("page_id", pageId).put("disabled", false))
    }

    "await_pages" -> {
        ready()
        val presentArr = args.optJSONArray("present") ?: JSONArray()
        val absentArr = args.optJSONArray("absent") ?: JSONArray()
        val presentTitles = mutableListOf<String>()
        for (i in 0 until presentArr.length()) presentTitles.add(presentArr.getString(i))
        val absentTitles = mutableListOf<String>()
        for (i in 0 until absentArr.length()) absentTitles.add(absentArr.getString(i))

        val budgetMs = args.optLong("timeout_ms", 6000L)
        val deadline = System.currentTimeMillis() + budgetMs
        var lastSeenTitles = emptyList<String>()
        while (System.currentTimeMillis() < deadline) {
            val menuPages = getMenuPages().getOrThrow()
            lastSeenTitles = menuPages.map { it.title }
            val hasAllPresent = presentTitles.all { pt -> menuPages.any { it.title == pt } }
            val hasNoAbsent = absentTitles.all { at -> menuPages.none { it.title == at } }
            if (hasAllPresent && hasNoAbsent) {
                val res = success(JSONObject().put("pages", JSONArray(lastSeenTitles)))
                return res
            }
            delay(20)
        }
        throw CommandFailure("timeout", "await_pages timed out. Present wanted $presentTitles, absent wanted none of $absentTitles. Last seen titles: $lastSeenTitles")
    }

    "pages" -> {
        ready()
        val out = JSONArray()
        for (page in getMenuPages().getOrThrow()) {
            out.put(
                JSONObject()
                    .put("page_id", page.pageId)
                    .put("title", page.title)
                    .put("disabled", getPageIsDisabled(page.pageId).getOrElse { false })
            )
        }
        success(JSONObject().put("pages", out))
    }

    // The read behind the Disabled Pages screen, split the way the screen
    // splits it. Lets a test check the list without driving Compose.
    "disabled_pages" -> {
        ready()
        val rows = z.zndroid.db.reads.getDisabledPages().getOrThrow()
        val mainMenu = JSONArray()
        val other = JSONArray()
        for (row in rows) {
            val entry = JSONObject()
                .put("page_id", row.pageId)
                .put("title", row.title)
            if (row.isMainMenuPage) mainMenu.put(entry) else other.put(entry)
        }
        success(JSONObject().put("main_menu", mainMenu).put("other", other))
    }

    "blocks" -> {
        ready()
        val pageId = requireString(args, "page_id")
        val out = JSONArray()
        for (row in getBlocksForPageOrdered(pageId).getOrThrow()) {
            out.put(
                JSONObject()
                    .put("block_id", row.blockId)
                    .put("text", row.content)
                    .put("is_title", row.isTitle)
            )
        }
        success(JSONObject().put("blocks", out))
    }

    else -> null
    }
}

internal suspend fun e2eNavCommands(cmd: String, args: JSONObject): JSONObject? {
    return when (cmd) {
    "nav_state" -> {
        val reader = E2eNavBridge.navState
            ?: throw CommandFailure("not_ready", "E2eNavBridge not registered")
        val state = withContext(Dispatchers.Main) { reader() }
        success(state)
    }

    "open_page" -> {
        ready()
        val pageId = requireString(args, "page_id")
        val pages = getMenuPages().getOrThrow()
        if (pages.none { it.pageId == pageId }) {
            throw CommandFailure("bad_args", "page_id $pageId not in getMenuPages")
        }
        val openFn = E2eNavBridge.openPage
            ?: throw CommandFailure("not_ready", "E2eNavBridge openPage not registered")
        withContext(Dispatchers.Main) { openFn(pageId) }
        val readyArgs = JSONObject().put("page_id", pageId)
        E2eEditorCommands.awaitPageReady(readyArgs)
        val blocks = getBlocksForPageOrdered(pageId).getOrThrow()
        val state = withContext(Dispatchers.Main) { E2eNavBridge.navState?.invoke() ?: JSONObject() }
        success(state.put("blocks", blocks.size))
    }

    "go_back" -> {
        val reader = E2eNavBridge.navState
            ?: throw CommandFailure("not_ready", "E2eNavBridge not registered")
        val beforeState = withContext(Dispatchers.Main) { reader() }
        val beforeRoute = beforeState.optString("route", "")
        val beforeDepth = beforeState.optInt("depth", 0)
        if (beforeDepth <= 1 || beforeRoute == "nav_page") {
            throw CommandFailure("bad_args", "cannot go back from root route '$beforeRoute'")
        }
        val backFn = E2eNavBridge.goBack
            ?: throw CommandFailure("not_ready", "E2eNavBridge goBack not registered")
        withContext(Dispatchers.Main) { backFn() }
        val deadline = System.currentTimeMillis() + 3000L
        var currentState = beforeState
        while (System.currentTimeMillis() < deadline) {
            delay(20)
            currentState = withContext(Dispatchers.Main) { reader() }
            if (currentState.optString("route", "") != beforeRoute || currentState.optInt("depth", 0) < beforeDepth) {
                val res = success(currentState)
                return res
            }
        }
        throw CommandFailure("timeout", "go_back failed to change destination from $beforeRoute")
    }

    else -> null
    }
}
