# page_input_executor - file guide
Checked 2026-12-20.

The executor half of the page input queue: one task applying queued items strictly in order, mirroring web's page_input_executor files.

- MainForApplyingQueuedPageInputInOrder.kt: runExecutor, applyOneItem, the shared timeout constants, target resolution (resolveTargetBlockId, waitForTargetHandle, dropForMissingTarget), AppliedItem. Entry point.
- ApplyOneKeyPressSnapshotDecideAndRunIntent.kt: applyOneKeyPress (snapshot, decide, replay or runIntent), awaitStructuralDestination, applyCaretDestination.
- MainForReconcilingEditorTextBeforeInput.kt: applyReconcile, reconcileBeforeInput, waitWhileEditingIsLocked.
- ApplyEditorReportedText.kt: the report from the editor that owns the mirror. Writes nothing (invented on Android).
- ApplyTypedTextToTheTargetEditor.kt: pushes typed text / edits to an editor (via Cm).
- ApplyUserPointedAtEditor.kt: resolves which block a physical editor input belongs to.
- PlaceCaretInBlockOnceItsEditorIsReady.kt: applies a caret destination (setSelection, focus, scroll, log).
- ReconcileEditorTextWithContentWhenContentChangedFromOutside.kt: pushes content into CM6 under the two-part rule.

Entry points: MainForApplyingQueuedPageInputInOrder.kt.