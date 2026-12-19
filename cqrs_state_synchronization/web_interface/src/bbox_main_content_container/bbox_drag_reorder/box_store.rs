//! The physics truth for the drag black box: the `Vec<Block>` the cascade
//! steps, the per-block handle registry, and the block-id -> internal-id map.
//!
//! This file is the meeting place for the truth. Who touches it, by file:
//!
//! - `sync.rs` replaces the vec in `fast_add` / `fast_delete` / `full_rebuild`,
//!   inserts into `id_map` in `fast_add` and `full_rebuild`, and removes from
//!   it in `fast_delete`. The removal matters: without it a block deleted and
//!   re-added would keep its old internal id, and write_back would have pruned
//!   the handle that id's mounted child still holds.
//! - `apply_move.rs` installs a committed reorder (mutates the vec).
//! - `heights.rs` writes `h` and `measured` from ResizeObserver reports.
//! - `mouse.rs` writes `ghost` for the vacuum path.
//! - `write_back.rs` is the only place that touches `handles` — creating,
//!   diffing and pruning them.
//! - The interval in `drag_reorder_black_box.rs` borrows the vec to run `step`.
//!
//! The `Arc<Mutex<_>>` wrapper (in place of `Rc<RefCell<_>>`) exists so that
//! `BoxStore` is `Send`: `For`'s `children` closure and the `<div>`'s
//! `on:mouseleave` handler both require a `Send` capture, and the store is
//! reached from them. This is wasm, so there is no actual contention; the
//! mutex is uncontended in practice and never poisoned across threads.
//!
//! Component-local on purpose: not shared across the app, not in
//! `complex_state/`.

use std::collections::HashMap;
use std::sync::{Arc, Mutex, MutexGuard};

use super::box_handle::BoxHandle;
use super::layout::LayoutBlock;

pub(crate) struct Inner {
    pub(crate) blocks: Vec<LayoutBlock>,
    pub(crate) handles: HashMap<usize, BoxHandle>,
    pub(crate) id_map: HashMap<String, usize>,
    pub(crate) next_id: usize,
    /// For each group_start block id, every row of its group in page order
    /// (start, children, end). Written by `sync`, read when a group header
    /// starts a drag.
    pub(crate) group_members_of_start: HashMap<String, Vec<String>>,
}

#[derive(Clone)]
pub(crate) struct BoxStore {
    inner: Arc<Mutex<Inner>>,
}

impl BoxStore {
    pub(crate) fn new() -> Self {
        Self {
            inner: Arc::new(Mutex::new(Inner {
                blocks: Vec::new(),
                handles: HashMap::new(),
                id_map: HashMap::new(),
                next_id: 1,
                group_members_of_start: HashMap::new(),
            })),
        }
    }

    pub(crate) fn borrow(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().expect("BoxStore mutex poisoned")
    }

    pub(crate) fn borrow_mut(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().expect("BoxStore mutex poisoned")
    }

    pub(crate) fn get_handle(&self, id: usize) -> Option<BoxHandle> {
        self.inner
            .lock()
            .expect("BoxStore mutex poisoned")
            .handles
            .get(&id)
            .cloned()
    }
}
