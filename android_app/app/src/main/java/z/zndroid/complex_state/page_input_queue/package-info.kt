package z.zndroid.complex_state.page_input_queue

/**
 * The page input queue: one owner task, two handles, one registry of per-block
 * editor handles.
 *
 * Mirror of
 * `cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/`.
 * `QueuedInput.kt` carries the item set, the target rule and the reconcile rule
 * written platform-neutrally; read that first.
 *
 * Who touches what, and why:
 *
 * - `PageInputQueueMain.kt` — the constructor (`spawnTaskAndGetHandles`) and the
 *   global caller handle. Touched by `MainApplication` (once, at startup) and by
 *   everything below that needs to push.
 * - `Focus.kt` — `focusAtStart` / `focusAtEnd` / `focusAtPos` / `focusStay`. The
 *   caller pov for "put the caret here". Touched by `PageSession`'s structural
 *   methods and by `ViewPage`'s link insert. Nothing else may move a caret.
 * - `PageInputQueueCallerHandle.kt` — one send per item kind. Touched by
 *   `EditableBlock` (captured input, reconcile requests) and by `PageSession`
 *   (reconcile after a remote merge).
 * - `EditorHandlesRegistry.kt` — block id to `EditorHandle`. Written by
 *   `EditableBlock` when its editor is ready and cleared when it goes away; read
 *   by the executor.
 * - `EditorHandle.kt` — how the executor talks to one editor. The only place that
 *   may move a caret or write editor text, together with the executor itself.
 * - `TaskThatOwnsThePageInputQueue.kt` — the queue. Nothing outside this package
 *   touches it.
 * - `PageInputQueueExecutorHandle.kt` — the executor's pull side. Only
 *   `page_input_executor/` reads it.
 */
