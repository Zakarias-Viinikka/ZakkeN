# complex_state/page_input_queue - file guide
Checked 2026-12-20.

The page input queue, mirroring web's complex_state/page_input_queue.rs files. One owner task, two handles, a registry of editor handles.

- QueuedInput.kt: data types (items, KeyModifiers, target and reconcile rules). Read first.
- PageInputQueueMain.kt: spawnTaskAndGetHandles(), handle installers, shutDownPageInputQueue().
- TaskThatOwnsThePageInputQueue.kt: runOwnerTask, the single owner loop that accepts input in capture order.
- PageInputQueueCallerHandle.kt, PageInputQueueExecutorHandle.kt: the two ends of the queue.
- EditorHandle.kt: one block's editor (get text, set text, selection, focus).
- EditorHandlesRegistry.kt: blockId -> EditorHandle, tokens, waitForEditorHandle.
- Focus.kt: focusAtStart / focusAtEnd / focusAtPos, push a caret destination into the queue.
- ReceivingInput.kt: which block the soft keyboard feeds, or null.

Entry points: PageInputQueueMain.kt, QueuedInput.kt.
