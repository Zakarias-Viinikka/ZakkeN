package z.zndroid.complex_state

/**
 * Complex state: one file per thing whose state is created in one place and
 * touched from many.
 *
 * Kotlin has no `mod.rs`, so each folder here is a package and the file names
 * carry the meaning. What the folder is for is unchanged from the convention:
 * when state is touched from several call sites and you can only look at one
 * file at a time, you cannot tell who writes it. The folder is that thing's
 * meeting place.
 *
 * Contents:
 * - `page_input_queue/` — the queue every piece of page input goes through. One
 *   owner task, a caller handle, an executor handle, and the per-block
 *   `EditorHandle` registry. Mirror of
 *   `cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/`.
 */
