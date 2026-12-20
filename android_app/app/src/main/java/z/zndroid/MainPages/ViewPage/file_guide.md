# MainPages/ViewPage - file guide
Checked 2026-12-20.

The page editor screen: one page open, its blocks, markers, menu and drag handles.

- ViewPage.kt: the screen. Creates the PageSession, loads blocks, wires the special menu, marker actions, action bubble, drag handles, remote-merge refresh and flush on leave. Main entry point.
- EditableBlock.kt: one block row. Hosts the block's WebView, forwards CM events to PageSession (onInput, keys via markdown_conversion/keys.kt::decide), the snapshotFlow reconcile trigger, focus and marker overlay.
- editor_effects_for_one_block.kt: the four effects EditableBlock calls (ReconcileAppCopyWithEditorWhenTheEditorIsReady, PushMarkerOverlayWhenItChanges, LabelWikilinksWithPageTitlesWhenTheTextChanges, MakeEditorNonEditableWhileLockedOrHidden).
- main_for_placing_markers_linking_to_pages_and_deleting_groups.kt: mainForPlacingAMarkerAtTheCaretInTheFocusedBlock, caretForMarker, mainForInsertingAWikilinkAtTheCaret, mainForDeletingTheGroupAtTheCaret; called from ViewPage.
- ActionBubble.kt: the action bubble and overlay (add block, etc.) and pickers.
- main_for_marker_actions.kt: copy / cut / delete of the marked selection.
- AdminViewOfPage.kt: dev-only view of the page mirror rows vs yrs blocks (ComparisonCard).

Entry points: ViewPage.kt, EditableBlock.kt.
