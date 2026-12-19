use leptos::prelude::*;

use super::black_box_state::BlackBoxState;
use super::layout::commit;
use super::rebuild::rebuild_world;
use super::write_back::write_back;

pub fn apply_heights(pairs: Vec<(usize, f32)>, state: &BlackBoxState) {
    let pc = state.page_count.get_untracked();

    let touched = {
        let mut inner = state.store.borrow_mut();
        let mut touched = false;
        for (id, h) in pairs {
            if let Some(b) = inner.blocks.iter_mut().find(|b| b.internal_id == id) {
                if !b.measured || (b.h - h).abs() >= 0.5 {
                    touched = true;
                }
                b.h = h;
                b.measured = true;
            }
        }
        if touched {
            let snap_ids: Vec<usize> = inner.blocks.iter().map(|b| b.internal_id).collect();
            let mut all_orders: Vec<Vec<usize>> = Vec::with_capacity(pc);
            for p in 0..pc {
                all_orders.push(state.rapier.page_order(p));
            }
            commit(&mut inner.blocks, &all_orders, &snap_ids);
        }
        touched
    };

    if !touched {
        return;
    }

    write_back(state);
    {
        let inner = state.store.borrow();
        rebuild_world(&state.rapier, &inner.blocks, pc);
    }
}
