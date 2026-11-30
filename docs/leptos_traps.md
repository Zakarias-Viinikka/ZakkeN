# Leptos traps

Written 2026-11-30. Three reactive-lifecycle traps that cost real time
in `web_interface`, none specific to the place they were hit. Worth
reading before writing new reactive code anywhere in the crate.

## Owner-scoped `RwSignal`

`RwSignal::new(v)` binds the signal to the current reactive owner —
usually the `Effect`, `Callback` or component the `new` call runs
inside. When that owner is disposed (an `Effect` re-runs, a component
unmounts), every `RwSignal` created inside it is disposed too. Reading
one afterwards panics:

    you tried to access a reactive value which was defined at <file>,
    but it has already been disposed

Two things make this worse than it looks.

The reported location is the *reader*'s file. So the panic points at
whatever finally tried to read the signal, not at the `RwSignal::new`
that created it inside the wrong context. If the panic points at a
`write_back`, look for where the signal was created, not where it was
read.

The bug shows up on the *next* run of the owner, not the first. A
component whose `Effect` runs once at mount looks fine; the same
component's `Effect` re-running with new props panics on the second
render.

`ArcRwSignal::new(v)` is tied only to its Arc count. It survives its
creator.

Rule: a signal created inside an `Effect`, `Callback` or `spawn_local`
that must outlive that body must be `ArcRwSignal`. Every field of
`BoxHandle` in the drag black box is `ArcRwSignal` for exactly this
reason: handles are created inside `sync_from_props`, which runs inside
an `Effect`, so a plain `RwSignal` would be disposed on the next
add/remove/reorder and the next `write_back` would panic reading it.

## `For`'s `children` requires `Send`

`leptos::For`'s `children` closure is bound by `Send`, even in a
single-threaded wasm app. That bound propagates to whatever the closure
captures, so a store held as `Rc<RefCell<T>>` in the child does not
compile:

    `Rc<RefCell<Inner>>` cannot be sent between threads safely
    ... within this `{closure@...}`

The bound also applies to the stage's `on:mouseleave` handler if the
store is captured there, so an `Rc` store can force a redesign outside
`For` too.

Two ways out. Make the store `Send`-compatible: `Arc<Mutex<T>>` instead
of `Rc<RefCell<T>>`. There is no contention, wasm is single-threaded.
Or keep the store out of the child closure and hand it only `Send`
values. The drag black box uses both: `BoxStore` is `Arc<Mutex<Inner>>`,
and `For` iterates a `Vec<usize>` of internal ids, with each child
looking its own `BoxHandle` up via `BoxStore::get_handle` on mount
instead of capturing the whole store.

## Non-reentrant `Mutex` on wasm

On wasm, std's `Mutex` runs on `std::sys::sync::mutex::no_threads`,
which is a single `AtomicBool` with `compare_exchange`. It panics on
recursive acquire:

    assertion `left == right` failed: cannot recursively acquire mutex
    left: true
    right: false

So a store borrow held across a `.set()` that re-enters the store
panics. Do this instead:

- Under one borrow, collect what you need: the diffs, the values, the
  ids.
- Close the borrow.
- Then apply every `.set()`.

`write_back` in the drag black box follows this shape: it gathers a
`Vec<BoxDiff>` of per-field changes under one `borrow_mut`, closes the
borrow, and only then applies the `.set()` calls. The same rule applies
to any `spawn_local` body — don't `await` while holding a wasm
`MutexGuard`, because the await may let another task run that takes the
same lock.

## The two panics look identical

The recursive-mutex panic and the disposed-signal panic can appear in
the same console log, because the disposed-signal panic fires while a
store guard is still held, and the panic handler's attempt to print
re-enters the store and panics too. Fix the disposed signal and both
go away.

## Where each hit

- Owner-scoped signal: `BoxHandle::new` called `RwSignal::new` from
  inside `sync_from_props` (an `Effect`); the crash surfaced in
  `write_back.rs` because that is the code that next read the signal.
- `Send` on `For`: forced `BoxStore` to `Arc<Mutex<Inner>>` and forced
  the view to iterate ids rather than `(id, handle)` pairs.
- Non-reentrant mutex: symptomatic alongside the disposed signal.
