# How a page's blocks are laid out, and how scrolling works

Written 2026-12-01. Covers the invisible part of ViewPage: the physics
engine that positions blocks, how a block's rendered height is measured,
where ghosts go, and how "scroll to this block" is done. None of it has a
visible counterpart in the UI, so nothing here can be discovered by looking
at the app.

## The shape

`ViewPage` is a `Column(verticalScroll)` containing `CascadeColumn`, not a
`LazyColumn`. Every block is composed, always. That is a deliberate
consequence of the engine needing a height for every block, and it is why a
very long page costs more than it would in a lazy list.

`cascade/` holds the engine:

- `CascadeController` / `CascadeColumn` - ported verbatim from the lab
  project `android_labs` (plus one `known`-ids guard in `setHeight`). Backed
  by `librapier2d_wrapper.so`.
- `rapier2d_wrapper.kt` and the `.so` were copied by hand from the lab.
  `update.sh` does not manage them. If `android_app/rapier2d_wrapper` is
  rebuilt, copy both again.
- `PageCascade` - one per open page. It maps String keys (block ids and
  ghost ids) to Long ids, and syncs the engine's blocks and order from the
  list it is given. New blocks snap into place; existing ones animate.
  Config: blockGap 8dp, all pads 0, mode FALL.

`ViewPage` builds `entries = buildPageEntries(session)`, which merges real
rows and ghosts, calls `cascade.sync(entries.map { it.key })` in a
`SideEffect`, and renders through `CascadeColumn` keyed by the engine's id.

## Height

Each block's WebView is sized from a measurement, not from its content:
`EditableBlock` keeps `webViewHeightDp`, filled by `Cm.getContentHeight`,
which reads the host element's `scrollHeight` in CSS px. CSS px equal
Compose dp here only because of the `<meta name="viewport">` in
`editor_host.html`; if a gap or a clip appears on a phone, check that first.
Until a measurement arrives the block renders at 44dp, so a newly mounted
block is briefly the wrong height.

The measurement is re-taken after change events and key intents (the
`delay(30)` tail in `EditableBlock`) and after `setText` (the `delay(60)`
tail in the text effect). Those delays are pacing for the engine, not
waits for correctness.

## Ghosts

A deleted block leaves a display-only `GhostRow` in `PageSession.ghosts`.
It is never in `rows`, never in the database, and never in the engine's
truth - it exists so the engine can animate it falling away. Ghosts spawn
for the block menu's Del, Backspace on an empty block, and Backspace at the
start of a block whose upper neighbour is empty. Backspace-merge does not
spawn one.

## Scrolling to a block

`PageScroll.scrollToBlock(blockId, density)` asks the engine for the block's
y and scrolls the page's `ScrollState` there. It is called from the
per-block `pendingFocus` effect, after two frame yields, and nowhere else -
there is no page-level scroll effect. `EditableBlock` still accepts a
`listState` and calls `animateScrollToItem` when one is passed, but
`ViewPage` passes `pageScroll` instead; that `LazyListState` path is left
over from before the engine.

## Known risks, from reading only

- The engine skips reflow while anything is moving, so very fast typing or
  a line wrap may leave positions briefly stale.
- A new block's first frame may overlap the block below until the animator
  picks it up.
- `blockW = 300f` in the config is copied from the lab and was never
  checked against a real phone width.
- The indent transition, the delete-ghost drop and the cascade all animate
  the same row at once during a split-then-type; nothing coordinates them.
