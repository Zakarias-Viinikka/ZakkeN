//! The one function that writes the physics truth into the per-box signals.
//!
//! Callers of [`write_back`]:
//! - the 16 ms interval, after `step` returns `true`
//! - `sync::finish_sync`, after the truth vec has been replaced
//! - `apply_move::apply_move`, after a drop has been committed
//! - `heights::apply_heights`, after a ResizeObserver pass has been committed
//! - `mouse::handle_mouse_up`, after the vacuum path mutates ghost flags
//!
//! Callers of [`clear_drag_visuals`]:
//! - `mouse::handle_mouse_up`, at the tail (after any drop branch)
//! - `drag_reorder_black_box` stage `on:mouseleave`
//! - `sync::finish_sync`
//!
//! The scatter never writes x/y for the currently-dragged block: the mouse
//! handler owns those signals while a drag is live, and `clear_drag_visuals`
//! restores them from truth on every exit path.

use leptos::prelude::*;
use std::collections::HashSet;

use super::black_box_state::BlackBoxState;
use super::box_handle::BoxHandle;
use super::box_store::{BoxStore, Inner};
use super::drag_state::{DragState, RectDragState};
use super::layout::stage_height;

struct BoxDiff {
    handle: BoxHandle,
    x: Option<f32>,
    y: Option<f32>,
    ghost: Option<bool>,
    measured: Option<bool>,
    is_title: Option<bool>,
    hidden: Option<bool>,
    in_group: Option<bool>,
    group_row: Option<bool>,
}

pub(crate) fn write_back(state: &BlackBoxState) {
    let dragged_ids: HashSet<usize> = match state.drag.get_untracked() {
        Some(d) => std::iter::once(d.id).chain(d.group_other_ids).collect(),
        None => HashSet::new(),
    };

    let mut pending: Vec<BoxDiff> = Vec::new();
    let mut ids: Vec<usize> = Vec::new();
    let stage_snapshot: f32;

    {
        let mut inner = state.store.borrow_mut();
        let Inner {
            blocks, handles, ..
        } = &mut *inner;

        for block in blocks.iter() {
            let handle = handles
                .entry(block.internal_id)
                .or_insert_with(|| BoxHandle::new(block.block_id.clone(), block.content.clone()))
                .clone();

            let dx = if dragged_ids.contains(&block.internal_id) {
                None
            } else if handle.x.get_untracked() != block.x {
                Some(block.x)
            } else {
                None
            };
            let dy = if dragged_ids.contains(&block.internal_id) {
                None
            } else if handle.y.get_untracked() != block.y {
                Some(block.y)
            } else {
                None
            };
            let dg = if handle.ghost.get_untracked() != block.ghost {
                Some(block.ghost)
            } else {
                None
            };
            let dm = if handle.measured.get_untracked() != block.measured {
                Some(block.measured)
            } else {
                None
            };
            let dt = if handle.is_title.get_untracked() != block.is_title {
                Some(block.is_title)
            } else {
                None
            };
            let dhd = if handle.hidden.get_untracked() != block.hidden {
                Some(block.hidden)
            } else {
                None
            };
            let dig = if handle.in_group.get_untracked() != block.in_group {
                Some(block.in_group)
            } else {
                None
            };
            let dgr = if handle.group_row.get_untracked() != block.group_row {
                Some(block.group_row)
            } else {
                None
            };

            if dx.is_some()
                || dy.is_some()
                || dg.is_some()
                || dm.is_some()
                || dt.is_some()
                || dhd.is_some()
                || dig.is_some()
                || dgr.is_some()
            {
                pending.push(BoxDiff {
                    handle: handle.clone(),
                    x: dx,
                    y: dy,
                    ghost: dg,
                    measured: dm,
                    is_title: dt,
                    hidden: dhd,
                    in_group: dig,
                    group_row: dgr,
                });
            }

            ids.push(block.internal_id);
        }

        stage_snapshot = stage_height(blocks.as_slice());
        let live: HashSet<usize> = ids.iter().copied().collect();
        handles.retain(|id, _| live.contains(id));
    }

    for diff in pending {
        if let Some(x) = diff.x {
            diff.handle.x.set(x);
        }
        if let Some(y) = diff.y {
            diff.handle.y.set(y);
        }
        if let Some(g) = diff.ghost {
            diff.handle.ghost.set(g);
        }
        if let Some(m) = diff.measured {
            diff.handle.measured.set(m);
        }
        if let Some(t) = diff.is_title {
            diff.handle.is_title.set(t);
        }
        if let Some(h) = diff.hidden {
            diff.handle.hidden.set(h);
        }
        if let Some(g) = diff.in_group {
            diff.handle.in_group.set(g);
        }
        if let Some(r) = diff.group_row {
            diff.handle.group_row.set(r);
        }
    }

    if state.stage_height.get_untracked() != stage_snapshot {
        state.stage_height.set(stage_snapshot);
    }

    let same_ids = state.ids.with_untracked(|prev| prev == &ids);
    if !same_ids {
        state.ids.set(ids);
    }
}

pub(crate) fn clear_drag_visuals(
    store: &BoxStore,
    drag: RwSignal<Option<DragState>>,
    rect_drag: RwSignal<Option<RectDragState>>,
) {
    if let Some(d) = drag.get_untracked() {
        for id in std::iter::once(d.id).chain(d.group_other_ids.clone()) {
            if let Some(handle) = store.get_handle(id) {
                let (x, y) = {
                    let inner = store.borrow();
                    inner
                        .blocks
                        .iter()
                        .find(|b| b.internal_id == id)
                        .map(|b| (b.x, b.y))
                        .unwrap_or((handle.x.get_untracked(), handle.y.get_untracked()))
                };
                if handle.x.get_untracked() != x {
                    handle.x.set(x);
                }
                if handle.y.get_untracked() != y {
                    handle.y.set(y);
                }
                if handle.dragging.get_untracked() {
                    handle.dragging.set(false);
                }
            }
        }
    }
    drag.set(None);
    rect_drag.set(None);
}
