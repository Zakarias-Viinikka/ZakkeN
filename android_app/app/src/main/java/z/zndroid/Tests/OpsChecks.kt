package z.zndroid.Tests

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import rustlib.my_yrs_lib.PositionToInsert
import rustlib.my_yrs_lib.docFromSnapshot
import z.zndroid.DbManager
import z.zndroid.Storage.StorageAccess
import z.zndroid.actions.createNewPage
import z.zndroid.actions.disablePage
import z.zndroid.actions.moveBlockToAnotherPage
import z.zndroid.actions.renamePage
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getMenuPages
import z.zndroid.db.reads.getPageBlob
import z.zndroid.db.reads.isMainMenuPage
import z.zndroid.complex_state.page_input_queue.CaretPlace
import z.zndroid.editor.PageSession

object OpsChecks {
    private suspend fun withScratchPage(name: String, body: suspend (pageId: String) -> Unit) {
        createNewPage(name).getOrThrow()
        val menu = getMenuPages().getOrThrow()
        val row = menu.firstOrNull { it.title == name }
            ?: error("Created page '$name' not in menu")
        val pageId = row.pageId
        try {
            body(pageId)
        } finally {
            DbManager.hardDeletePage(pageId)
        }
    }

    private suspend fun openSession(pageId: String): PageSession {
        val mirror = getBlocksForPageOrdered(pageId).getOrThrow()
        val blob = getPageBlob(pageId).getOrThrow()
        val userId = StorageAccess.getUserId()
        val isMainMenu = isMainMenuPage(pageId)
        val boss = docFromSnapshot(blob, userId, pageId, System.currentTimeMillis().toString())
        return PageSession(boss, pageId, isMainMenu, mirror) { }
    }

    private fun sessionRowIds(s: PageSession): List<String> = s.rows.map { it.blockId }

    private suspend fun mirrorIds(pageId: String): List<String> =
        getBlocksForPageOrdered(pageId).getOrThrow().map { it.blockId }

    private suspend fun verifyMirrorAndOrder(
        pageId: String,
        session: PageSession,
        problems: MutableList<String>,
        ctx: String
    ) {
        val mirror = mirrorIds(pageId)
        val sessionIds = sessionRowIds(session)
        if (mirror != sessionIds) {
            problems.add("$ctx: session rows $sessionIds != mirror $mirror")
        }
    }

    suspend fun createAndRename(): DevCheckResult {
        val id = "ops.create_and_rename"
        val name = "Ops create and rename"
        return try {
            withScratchPage("ops_create_${System.currentTimeMillis()}") { pageId ->
                renamePage(pageId, "renamed_ops").getOrThrow()

                val mirrorAfter = getBlocksForPageOrdered(pageId).getOrThrow()
                val titleAfter = mirrorAfter.firstOrNull { it.isTitle }?.content ?: "<none>"
                if (titleAfter != "renamed_ops") {
                    throw Exception("rename failed. titleAfter='$titleAfter'")
                }
            }
            pass(id, name, "create + rename round-trip succeeded")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    suspend fun splitMerge(): DevCheckResult {
        val id = "ops.split_merge"
        val name = "Ops split then merge"
        return try {
            withScratchPage("ops_split_${System.currentTimeMillis()}") { pageId ->
                val session = openSession(pageId)
                try {
                    session.onInput(1, TextFieldValue("hello", TextRange(5)))
                    session.onEnter(1, 3)
                    session.flush().getOrThrow()
                    val problems = mutableListOf<String>()
                    verifyMirrorAndOrder(pageId, session, problems, "after split")
                    if (session.rows.size != 3) problems.add("after split expected 3 rows, got ${session.rows.size}")
                    session.onBackspaceAtStart(2)
                    session.flush().getOrThrow()
                    verifyMirrorAndOrder(pageId, session, problems, "after merge")
                    if (session.rows.size != 2) problems.add("after merge expected 2 rows, got ${session.rows.size}")
                    if (problems.isNotEmpty()) throw Exception(problems.joinToString("; "))
                } finally {
                    session.boss.destroy()
                }
            }
            pass(id, name, "split then merge round-trip matched mirror")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    suspend fun deleteRules(): DevCheckResult {
        val id = "ops.delete_rules"
        val name = "Ops delete rules (title, only-body protected, multi-body allowed)"
        return try {
            withScratchPage("ops_delete_${System.currentTimeMillis()}") { pageId ->
                val session = openSession(pageId)
                try {
                    // Guard 1: title can never be deleted.
                    val before = session.rows.size
                    session.onDeleteBlock(0)
                    if (session.rows.size != before) throw Exception("Title delete was allowed")

                    // Guard 2: the only body block cannot be deleted.
                    session.onDeleteBlock(1)
                    if (session.rows.size != before) throw Exception("Only-body delete was allowed")

                    // Positive case: with two body blocks, one can be
                    // deleted. Split the existing body first.
                    session.onInput(1, TextFieldValue("first", TextRange(5)))
                    session.onEnter(1, 5)
                    session.flush().getOrThrow()
                    if (session.rows.size != 3) {
                        throw Exception("expected 3 rows after split, got ${session.rows.size}")
                    }
                    session.onDeleteBlock(2)
                    if (session.rows.size != 2) {
                        throw Exception("body delete refused when two bodies exist")
                    }
                    session.flush().getOrThrow()
                    val mirror = mirrorIds(pageId)
                    if (mirror.size != 2) throw Exception("mirror has ${mirror.size} rows, expected 2")
                } finally {
                    session.boss.destroy()
                }
            }
            pass(id, name, "title and only-body deletes refused; body delete allowed when 2 exist")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    suspend fun moveSamePage(): DevCheckResult {
        val id = "ops.move_same_page"
        val name = "Ops move same page"
        return try {
            withScratchPage("ops_move_${System.currentTimeMillis()}") { pageId ->
                val session = openSession(pageId)
                try {
                    session.onInput(1, TextFieldValue("A", TextRange(1)))
                    session.onEnter(1, 1)
                    session.onInput(2, TextFieldValue("B", TextRange(1)))
                    session.flush().getOrThrow()
                    val before = sessionRowIds(session)
                    session.onMoveUp(2)
                    session.flush().getOrThrow()
                    val problems = mutableListOf<String>()
                    verifyMirrorAndOrder(pageId, session, problems, "after move up")
                    if (before == sessionRowIds(session)) problems.add("row order did not change")
                    if (problems.isNotEmpty()) throw Exception(problems.joinToString("; "))
                } finally {
                    session.boss.destroy()
                }
            }
            pass(id, name, "move up reordered rows and mirror agreed")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    suspend fun moveCrossPage(): DevCheckResult {
        val id = "ops.move_cross_page"
        val name = "Ops move cross page"
        return try {
            val fromName = "ops_from_${System.currentTimeMillis()}"
            withScratchPage(fromName) { fromPageId ->
                withScratchPage("ops_to_${System.currentTimeMillis()}") { toPageId ->
                    val fromSession = openSession(fromPageId)
                    val toSession = openSession(toPageId)
                    try {
                        fromSession.onInput(1, TextFieldValue("traveler", TextRange(8)))
                        fromSession.flush().getOrThrow()
                        val movedBlockId = fromSession.rows[1].blockId
                        val targetAbove = toSession.rows.last().blockId

                        moveBlockToAnotherPage(
                            fromSession.boss,
                            toSession.boss,
                            movedBlockId,
                            targetAbove,
                            null
                        ).getOrThrow()

                        val fromMirror = mirrorIds(fromPageId)
                        if (movedBlockId in fromMirror) {
                            throw Exception("block still in source mirror after move: $fromMirror")
                        }
                        val toMirror = mirrorIds(toPageId)
                        if (movedBlockId !in toMirror) {
                            throw Exception("block not in target mirror after move: $toMirror")
                        }
                        val toBlocks = getBlocksForPageOrdered(toPageId).getOrThrow()
                        val moved = toBlocks.firstOrNull { it.blockId == movedBlockId }
                            ?: throw Exception("moved block missing from target mirror rows")
                        if (moved.content != "traveler") {
                            throw Exception("moved content='${moved.content}', expected 'traveler'")
                        }
                    } finally {
                        fromSession.boss.destroy()
                        toSession.boss.destroy()
                    }
                }
            }
            pass(id, name, "block moved source→target; source no longer has it, target does")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    suspend fun disableHidesFromMenu(): DevCheckResult {
        val id = "ops.disable_hides_from_menu"
        val name = "Ops disable hides from menu"
        return try {
            val scratch = "ops_disable_${System.currentTimeMillis()}"
            createNewPage(scratch).getOrThrow()
            val menu = getMenuPages().getOrThrow()
            val row = menu.firstOrNull { it.title == scratch }
                ?: throw Exception("Scratch page not in menu")
            val pageId = row.pageId
            try {
                disablePage(pageId).getOrThrow()
                val after = getMenuPages().getOrThrow()
                if (after.any { it.pageId == pageId }) {
                    throw Exception("Disabled page still in menu")
                }
            } finally {
                DbManager.hardDeletePage(pageId)
            }
            pass(id, name, "page disappeared from menu after disable")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    suspend fun multilinePaste(): DevCheckResult {
        val id = "ops.multiline_paste"
        val name = "Ops multi-line paste and soft-keyboard split"
        return try {
            withScratchPage("ops_paste_${System.currentTimeMillis()}") { pageId ->
                val session = openSession(pageId)
                try {
                    val problems = mutableListOf<String>()
                    session.onInput(1, TextFieldValue("ab", TextRange(2)))
                    session.onMultiLineInput(1, TextFieldValue("aX\r\nY\r\nZb", TextRange(8)))
                    val pasteFocus = session.lastCaretRequest
                    if (pasteFocus == null ||
                        pasteFocus.blockId != session.rows[3].blockId ||
                        pasteFocus.place !is CaretPlace.At ||
                        pasteFocus.place.utf16Pos != 1
                    ) {
                        problems.add("paste focus expected (row3, 1), got $pasteFocus")
                    }
                    session.onMultiLineInput(3, TextFieldValue("aX", TextRange(2)))
                    session.onInput(3, TextFieldValue("hello", TextRange(5)))
                    session.onMultiLineInput(3, TextFieldValue("he\nllo", TextRange(3)))
                    session.flush().getOrThrow()

                    val mirror = getBlocksForPageOrdered(pageId).getOrThrow()
                    val expectedContents = listOf(mirror[0].content, "aX", "Y", "he", "llo")
                    val actualContents = mirror.map { it.content }
                    if (actualContents != expectedContents) {
                        problems.add("expected mirror $expectedContents, got $actualContents")
                    }
                    verifyMirrorAndOrder(pageId, session, problems, "after multiline paste")
                    val splitFocus = session.lastCaretRequest
                    if (splitFocus == null ||
                        splitFocus.blockId != session.rows[4].blockId ||
                        splitFocus.place !is CaretPlace.At ||
                        splitFocus.place.utf16Pos != 0
                    ) {
                        problems.add("split focus expected (row4, 0), got $splitFocus")
                    }
                    if (problems.isNotEmpty()) throw Exception(problems.joinToString("; "))
                } finally {
                    session.boss.destroy()
                }
            }
            pass(id, name, "multi-line paste and soft-keyboard split matched mirror and cursor")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    /**
     * The pure group rules, no DB: the same assertions as the Rust unit tests in
     * `web_interface/src/group_structure.rs`. Built from in-memory rows so it
     * does not need a page with real group markers.
     */
    suspend fun groupRules(): DevCheckResult {
        val id = "ops.group_rules"
        val name = "Ops group structure rules"
        return try {
            fun row(blockId: String, text: String = "", meta: String = "", isTitle: Boolean = false) =
                z.zndroid.editor.BlockRow(blockId, isTitle, text, meta)
            fun start(gid: String, hide: Boolean) =
                row("s-$gid", meta = z.zndroid.editor.groupStartMeta(gid, hide))
            fun end(gid: String) =
                row("e-$gid", meta = z.zndroid.editor.groupEndMeta(gid))

            val rows = listOf(
                row("a", "a"),
                start("g1", false),
                row("c1", "c1"),
                row("c2", "c2"),
                end("g1"),
                row("b", "b"),
            )
            fun require(cond: Boolean, msg: String) {
                if (!cond) throw Exception(msg)
            }
            // kindOf
            require(z.zndroid.editor.kindOf(row("x")) is z.zndroid.editor.RowKind.Text, "empty meta is Text")
            require(z.zndroid.editor.kindOf(row("x", meta = "not json")) is z.zndroid.editor.RowKind.Text, "garbage meta is Text")
            require(
                z.zndroid.editor.kindOf(rows[1]) == z.zndroid.editor.RowKind.GroupStart("g1", false),
                "start parsed"
            )
            require(
                z.zndroid.editor.kindOf(rows[4]) == z.zndroid.editor.RowKind.GroupEnd("g1"),
                "end parsed"
            )
            // spans
            val spans = z.zndroid.editor.groupSpans(rows)
            require(spans.size == 1, "one span, got ${spans.size}")
            require(spans[0].startIdx == 1 && spans[0].endIdx == 4, "span 1..4, got ${spans[0]}")
            require(spans[0].groupId == "g1", "groupId g1")
            // containing
            require(z.zndroid.editor.groupSpanContaining(rows, 0) == null, "0 not in group")
            require(z.zndroid.editor.groupSpanContaining(rows, 1) != null, "start is in group area")
            require(z.zndroid.editor.groupSpanContaining(rows, 3) != null, "child is in group area")
            require(z.zndroid.editor.groupSpanContaining(rows, 4) == null, "end is not an area")
            // caret eligibility
            require(z.zndroid.editor.caretEligibleRowBelow(rows, 0) == 1, "below 0 = 1")
            require(z.zndroid.editor.caretEligibleRowBelow(rows, 1) == 2, "below 1 = 2")
            require(z.zndroid.editor.caretEligibleRowBelow(rows, 2) == 3, "below 2 = 3")
            require(z.zndroid.editor.caretEligibleRowBelow(rows, 3) == 5, "below 3 skips end = 5")
            require(z.zndroid.editor.caretEligibleRowAbove(rows, 5) == 3, "above 5 = 3")
            require(z.zndroid.editor.caretEligibleRowAbove(rows, 0) == null, "above 0 = none")
            // text_row_above
            require(z.zndroid.editor.textRowAbove(rows, 5) == 3, "text above 5 = last child")
            require(z.zndroid.editor.textRowAbove(rows, 2) == 1, "text above first child = group title")
            // collapsed
            val collapsed = rows.toMutableList().also { it[1] = start("g1", true) }
            require(!z.zndroid.editor.isCaretEligible(collapsed, 2), "hidden child not eligible")
            require(z.zndroid.editor.isCaretEligible(collapsed, 1), "group title still eligible")
            require(z.zndroid.editor.caretEligibleRowBelow(collapsed, 1) == 5, "below title skips hidden children and end")
            require(z.zndroid.editor.caretEligibleRowAbove(collapsed, 5) == 1, "above 5 = group title")
            require(z.zndroid.editor.textRowAbove(collapsed, 5) == 1, "text above 5 = group title")
            // range
            require(!z.zndroid.editor.rangeTouchesExistingGroup(rows, 0, 0), "0..0 free")
            require(z.zndroid.editor.rangeTouchesExistingGroup(rows, 0, 2), "0..2 touches")
            require(z.zndroid.editor.rangeTouchesExistingGroup(rows, 2, 3), "2..3 inside")
            require(z.zndroid.editor.rangeTouchesExistingGroup(rows, 1, 4), "1..4 contains")
            require(!z.zndroid.editor.rangeTouchesExistingGroup(rows, 5, 5), "5..5 free")
            // empty group
            require(!z.zndroid.editor.groupIsEmpty(rows, spans[0]), "with children not empty")
            val emptied = listOf(row("a", "a"), start("g1", false), end("g1"))
            val emptySpan = z.zndroid.editor.groupSpans(emptied)[0]
            require(z.zndroid.editor.groupIsEmpty(emptied, emptySpan), "no children + empty title is empty")
            val titled = listOf(row("a", "a"), row("s-g1", "title", z.zndroid.editor.groupStartMeta("g1", false)), end("g1"))
            require(
                !z.zndroid.editor.groupIsEmpty(titled, z.zndroid.editor.groupSpans(titled)[0]),
                "title with text stays"
            )
            // visuals
            val vis = z.zndroid.editor.groupRowVisuals(collapsed)
            require(vis["c1"]?.hidden == true, "child hidden in collapsed")
            require(vis["e-g1"]?.hidden == true, "end hidden in collapsed")
            require(vis["s-g1"]?.hidden == false, "start visible in collapsed")
            require(vis["s-g1"]?.toggleLabel == "show", "collapsed toggle says show")
            require(z.zndroid.editor.groupRowVisuals(rows)["s-g1"]?.toggleLabel == "hide", "open toggle says hide")
            // unbalanced does not throw
            val unbal = listOf(row("a", "a"), start("g9", false), row("c", "c"))
            require(z.zndroid.editor.groupSpans(unbal).isEmpty(), "unpaired start ignored")
            require(!z.zndroid.editor.groupsAreBalanced(unbal), "unbalanced detected")
            require(z.zndroid.editor.groupsAreBalanced(rows), "balanced detected")
            pass(id, name, "group kind, spans, caret skipping, range and visuals match web")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }

    suspend fun unicodeEdit(): DevCheckResult {
        val id = "ops.unicode_edit"
        val name = "Ops unicode edit (accents, emoji, split mid-string)"
        return try {
            withScratchPage("ops_unicode_${System.currentTimeMillis()}") { pageId ->
                val session = openSession(pageId)
                try {
                    val text = "aåäö🙂end"
                    session.onInput(1, TextFieldValue(text, TextRange(text.length)))
                    session.onEnter(1, 4)
                    session.flush().getOrThrow()
                    val mirror = mirrorIds(pageId)
                    if (mirror.size != 3) {
                        throw Exception("expected 3 mirror rows after unicode split, got ${mirror.size}")
                    }
                    val rows = getBlocksForPageOrdered(pageId).getOrThrow()
                    val joined = rows[1].content + rows[2].content
                    if (joined != text) {
                        throw Exception("after split, joined=$joined != original=$text")
                    }
                } finally {
                    session.boss.destroy()
                }
            }
            pass(id, name, "unicode split matched mirror")
        } catch (e: Exception) {
            fail(id, name, "Exception: ${e.message}", e.stackTraceToString())
        }
    }
}