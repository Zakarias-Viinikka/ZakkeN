package z.zndroid.MainPages.ViewPage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.combine
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.complex_state.plexgetEditingLockedFlow
import z.zndroid.db.reads.getTitlesForPageIds
import z.zndroid.editor.BlockRow
import z.zndroid.editor.PageSession
import z.zndroid.editor.hiddenInCollapsedGroup
import z.zndroid.editor.overlayForBlock
import z.zndroid.markdown_conversion.Cm
import z.zndroid.markdown_conversion.MarkerOverlay
import z.zndroid.markdown_conversion.PageTitle
import z.zndroid.markdown_conversion.main_for_on_link_click.pageIdsInText

/**
 * The effects that wire ONE block's editor to the rest of the app. Each one
 * waits for `editorReady` (the block's handle is registered) and then only
 * queues work or pushes display state; none of them writes text into the
 * editor or moves the caret. The main entry is the [EditableBlock] composable.
 */

/**
 * THE single guaranteed reconcile trigger. Android's equivalent of the Effect
 * in web's markdown_conversion.rs: whenever the app's copy of this block's text
 * differs from the last text the editor reported, ask the executor to
 * reconcile. It watches the text itself (a snapshotFlow on the Compose state)
 * instead of relying on each writer to remember a manual push, so split, merge,
 * multi-line paste and remote merge are all covered, including any future
 * writer. This does NOT push text into the editor: it only queues a
 * reconcile item, and the executor applies the one-way rule (the editor wins
 * when it has unreported text). `handleChanges` writes
 * `lastTextReportedByEditor` BEFORE the app's copy, so the app's own echo of an
 * editor change reads as equal here and does nothing. Gated on editorReady so
 * an item is never queued for a handle that is not registered yet; the first
 * emission after ready covers anything written before the editor was reachable.
 */
@Composable
internal fun ReconcileAppCopyWithEditorWhenTheEditorIsReady(row: BlockRow, editorReady: Boolean) {
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        snapshotFlow { row.textFieldValue.text }.collect { appText ->
            if (appText != row.lastTextReportedByEditor.get()) {
                val caller = plexgetPageInputQueueCallerHandle()
                if (caller == null) {
                    android.util.Log.e(
                        "EditableBlock",
                        "err_msg=page input queue is not initialized, so block " +
                            "${row.blockId} was not reconciled, " +
                            "method=reconcileTriggerEffect, " +
                            "file=MainPages/ViewPage/editor_effects_for_one_block.kt",
                    )
                } else {
                    caller.pushReconcileBlockWithContent(row.blockId, 0)
                }
            }
        }
    }
}

/**
 * Pushes the marker overlay this block should draw: its own badges, and the
 * part of the marker selection that falls inside its text. Derived from the
 * whole block list, which changes on every keystroke, so an identical push is
 * skipped — without that guard every block would get an empty push per
 * character typed anywhere on the page. Same reason web's MarkdownConversion
 * guards its marker_overlay Effect.
 *
 * Rust-equivalent ownership of a marker's position is on this side: the
 * editor only draws. Mapping in the editor as well would leave two opinions
 * about where a marker went, which is how a badge ends up one character off.
 */
@Composable
internal fun PushMarkerOverlayWhenItChanges(
    session: PageSession,
    row: BlockRow,
    editorReady: Boolean,
) {
    var lastMarkerOverlay by remember(row.blockId) {
        mutableStateOf(MarkerOverlay())
    }
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        snapshotFlow {
            overlayForBlock(session.marker1, session.marker2, session.rows, row.blockId)
        }.collect { overlay ->
            if (overlay != lastMarkerOverlay) {
                lastMarkerOverlay = overlay
                Cm.setMarkers(row.blockId, overlay)
            }
        }
    }
}

/**
 * Labels `[[PageNav|id]]` links with the page's title, visually only. Mirror
 * of web's Effect in markdown_conversion.rs: fires when the editor is ready
 * and whenever the block's text changes (a link was inserted). Only ids this
 * block hasn't looked up yet cause a db read. The editor draws the label;
 * where the title comes from is decided here.
 */
@Composable
internal fun LabelWikilinksWithPageTitlesWhenTheTextChanges(row: BlockRow, editorReady: Boolean) {
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        val known = HashMap<String, PageTitle>()
        snapshotFlow { row.textFieldValue.text }.collect { text ->
            val missing = pageIdsInText(text).filter { !known.containsKey(it) }
            if (missing.isEmpty()) return@collect
            val found = getTitlesForPageIds(missing)
            found.onSuccess { titles ->
                if (titles.isEmpty()) return@onSuccess
                for ((pageId, title) in titles) {
                    known[pageId] = PageTitle(title, disabled = false)
                }
                Cm.setTitles(row.blockId, known)
            }.onFailure { e ->
                android.util.Log.e(
                    "EditableBlock",
                    "err_msg=title lookup for ${missing} failed: ${e.message}, " +
                        "method=wikilinkTitleEffect, " +
                        "file=MainPages/ViewPage/editor_effects_for_one_block.kt",
                )
            }
        }
    }
}

/**
 * The ONE place this editor's editability is decided. While an incoming letter
 * is being merged into the open page (the editing lock), the user must not be
 * able to type. Android has no ghost blocks, so the lock is the whole
 * condition. Keep it a single effect with a single setEditable call: two
 * effects that each wrote it would race and the last to run would win
 * regardless of the other (web keeps its ghost and lock in one Effect for the
 * same reason). Gated on editorReady, like web's `ready`; the flow replays its
 * current value, so a block that mounts while locked starts non-editable.
 *
 * A child of a collapsed group is hidden with CSS but its editor still
 * exists; making it non-editable too keeps a stray tap from putting a
 * caret inside a hidden block.
 */
@Composable
internal fun MakeEditorNonEditableWhileLockedOrHidden(
    session: PageSession,
    row: BlockRow,
    editorReady: Boolean,
) {
    LaunchedEffect(row.blockId, editorReady) {
        if (!editorReady) return@LaunchedEffect
        combine(
            plexgetEditingLockedFlow(),
            snapshotFlow { hiddenInCollapsedGroup(session.rows, row.blockId) },
        ) { locked, hidden -> locked || hidden }
            .collect { blocked ->
                Cm.setEditable(row.blockId, !blocked)
            }
    }
}
