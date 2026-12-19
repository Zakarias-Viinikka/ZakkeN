use leptos::ev;
use leptos::html::Div;
use leptos::prelude::*;

use super::apply_move::{apply_group_move, apply_move};
use super::black_box_state::BlackBoxState;
use super::drag_state::DRAG_THRESHOLD;
use super::layout::{BLOCK_W, RECT_H, RECT_W, VACUUM_PROXIMITY, VACUUM_W};
use super::types::{MoveEvent, MoveGroupEvent};
use super::write_back::{clear_drag_visuals, write_back};

pub fn handle_mouse_move(e: ev::MouseEvent, stage_ref: NodeRef<Div>, state: &BlackBoxState) {
    let Some(stage) = stage_ref.get() else {
        return;
    };
    let rect = stage.get_bounding_client_rect();
    let mx = e.client_x() as f32 - rect.left() as f32;
    let my = e.client_y() as f32 - rect.top() as f32;

    if let Some(mut d) = state.drag.get() {
        if !d.moved
            && ((mx - d.start.0).abs() > DRAG_THRESHOLD || (my - d.start.1).abs() > DRAG_THRESHOLD)
        {
            d.moved = true;
        }
        d.current = (mx - d.offset.0, my - d.offset.1);
        let dx = d.current.0 - d.origin.0;
        let dy = d.current.1 - d.origin.1;
        let current = d.current;
        let others: Vec<usize> = d.group_other_ids.clone();
        let handle = state.store.get_handle(d.id);
        state.drag.set(Some(d));
        if let Some(handle) = handle {
            handle.x.set(current.0);
            handle.y.set(current.1);
        }
        for other in others {
            if let Some(h) = state.store.get_handle(other) {
                let origin = {
                    let inner = state.store.borrow();
                    inner
                        .blocks
                        .iter()
                        .find(|b| b.internal_id == other)
                        .map(|b| (b.x, b.y))
                };
                if let Some((ox, oy)) = origin {
                    h.x.set(ox + dx);
                    h.y.set(oy + dy);
                }
            }
        }
    }

    if let Some(mut r) = state.rect_drag.get() {
        if !r.moved
            && ((mx - r.start.0).abs() > DRAG_THRESHOLD || (my - r.start.1).abs() > DRAG_THRESHOLD)
        {
            r.moved = true;
        }
        r.current = (mx - r.offset.0, my - r.offset.1);
        state.rect_drag.set(Some(r));
    }
}

pub fn handle_mouse_up(
    e: ev::MouseEvent,
    stage_ref: NodeRef<Div>,
    state: &BlackBoxState,
    on_move: Callback<MoveEvent>,
    on_move_group: Callback<MoveGroupEvent>,
) {
    let Some(stage) = stage_ref.get() else {
        clear_drag_visuals(&state.store, state.drag, state.rect_drag);
        return;
    };
    let rect = stage.get_bounding_client_rect();
    let ox = rect.left() as f32;
    let mx = e.client_x() as f32 - ox;

    if let Some(d) = state.drag.get_untracked() {
        let dragged = {
            let inner = state.store.borrow();
            inner.blocks.iter().find(|b| b.internal_id == d.id).cloned()
        };
        if let Some(dragged) = dragged {
            let in_vacuum = mx <= VACUUM_W + VACUUM_PROXIMITY;

            if !d.moved {
                // click with no movement: do nothing
            } else if in_vacuum {
                let stored_id = state.stored.get_untracked();
                if stored_id != Some(d.id) {
                    {
                        let mut inner = state.store.borrow_mut();
                        if let Some(prev) = stored_id {
                            if let Some(pb) =
                                inner.blocks.iter_mut().find(|b| b.internal_id == prev)
                            {
                                pb.ghost = false;
                            }
                        }
                        if let Some(db) = inner.blocks.iter_mut().find(|b| b.internal_id == d.id) {
                            db.ghost = true;
                        }
                    }
                    write_back(state);
                    state.stored.set(Some(d.id));
                }
            } else {
                let mut exclude: Vec<usize> = vec![d.id];
                exclude.extend(d.group_other_ids.iter().copied());
                if let Some((page, above)) = state.rapier.locate_drop(
                    (d.current.0 + BLOCK_W / 2.0, d.current.1 + dragged.h / 2.0),
                    &exclude,
                ) {
                    if d.group_other_ids.is_empty() {
                        apply_move(state, d.id, page, above, false, on_move);
                    } else {
                        let mut members = vec![d.id];
                        members.extend(d.group_other_ids.iter().copied());
                        apply_group_move(state, members, page, above, on_move_group);
                    }
                }
            }
        }
    }

    if let Some(rd) = state.rect_drag.get_untracked() {
        if rd.moved {
            if let Some(stored_id) = state.stored.get_untracked() {
                if let Some((page, above)) = state.rapier.locate_drop(
                    (rd.current.0 + RECT_W / 2.0, rd.current.1 + RECT_H / 2.0),
                    &[stored_id],
                ) {
                    apply_move(state, stored_id, page, above, true, on_move);
                }
            }
        }
    }

    clear_drag_visuals(&state.store, state.drag, state.rect_drag);
}