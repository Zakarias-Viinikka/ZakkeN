# How a page's blocks are laid out, and how scrolling works

Rewritten 2026-12-12, when the physics engine was removed. The file name is
kept so existing links still land here; nothing in it is a cascade any more.

## The shape

A page is ONE shared WebView (`PageEditorHost`) holding every block's editor.
Blocks are ordinary divs inside `editor_host.html`'s `#stage`, laid out in
normal document flow, so the page scrolls as one document. There is no
simulation anywhere: a block's position is its DOM position.

Kotlin creates a block's box with `Cm.create` -> `zkHost.createBlock`, which
appends the box at once and puts it at its index in the page order. The block's
EDITOR is built later, by the host page's own queue, and the host reports that
with `CmHost.postCreated` — that is the block's "ready".

Order comes from `PageSession.rows` (the mirror read through
`getBlocksForPageOrdered`, sorted by `frac_position` then block id). ViewPage
reads that list in its composition scope and pushes it with `Cm.setOrder` in a
`SideEffect`; `zkHost.setOrder` reconciles the stage with `insertBefore`, so an
up/down move only changes DOM position and lands instantly. The create calls
from the per-block `DisposableEffect`s reach the page before `setOrder` in the
same apply pass, but the page handles either arrival order.

## Building editors top-down

`editor_host.html` keeps a FIFO build queue. `requestBuild` builds the head of
it synchronously when nothing has been built in the last ~24 ms, and otherwise
schedules a drain: one block per frame, with `requestAnimationFrame` and a
50 ms `setTimeout` fallback so a paused rAF (a prewarmed WebView that is not
attached or visible) cannot stall the fill.

That is what makes the page-open number mean "the top of the page is typable":
the first block's editor is built without waiting for a frame, the rest fill in
behind it. `PageLoadTiming` publishes when the FIRST editor reports ready.

An unbuilt box has a CSS `min-height` of 32px, removed once it is built. It is
not needed for correctness — nothing can address an editor before it reports
ready, and a ready block always has every block above it built, so the layout
above it is final — it keeps the column length and the scrollbar roughly right
while the page fills in. Eyeball it against a real built body block if the
column looks off.

## Scrolling to a block

`PageScroll.scrollToBlock(blockId)` calls `Cm.scrollBlockIntoView`, which reads
the block's box with `getBoundingClientRect` in the host page and scrolls the
window when the box is off screen. It is called after a caret has been placed,
from the block that received it, and nowhere else — there is no page-level
scroll effect.

## What is gone

`cascade/PageCascade.kt`, `CascadeController.kt`, `CascadeColumn.kt`, the copied
`cascade/rapier2d_wrapper.kt`, both `librapier2d_wrapper.so` files, the Rust
crate `android_app/rapier2d_wrapper/` and `MainPages/Rapier2dTestPage.kt` were
deleted with the engine. Android's per-block scroll, WebView height measurement,
`GhostRow`, the delete drop and the indent transition went with them. The nav
page's Drop animation (the eye button hiding a page) is unrelated and stays.