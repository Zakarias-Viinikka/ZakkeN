use leptos::prelude::*;

use super::black_box_state::BlackBoxState;
use super::cascade::release_pass;
use super::layout::commit;
use super::rebuild::rebuild_world;
use super::types::{MoveEvent, MoveGroupEvent};
use super::write_back::write_back;

#[allow(clippy::too_many_arguments)]
pub fn apply_move(
    state: &BlackBoxState,
    moved_id: usize,
    dest_page: usize,
    above: Option<usize>,
    is_restore: bool,
    on_move: Callback<MoveEvent>,
) {
    let pc = state.page_count.get_untracked();
    let Some(src) = (0..pc).find(|&p| state.rapier.page_order(p).contains(&moved_id)) else {
        return;
    };

    let Some((moved_str, from_str, to_str, above_str, below_str)) = (|| {
        let mut inner = state.store.borrow_mut();

        // title and group rows never move on their own
        if inner
            .blocks
            .iter()
            .find(|b| b.internal_id == moved_id)
            .map(|b| b.is_title || b.group_row)
            .unwrap_or(false)
        {
            return None;
        }

        let mut all_orders: Vec<Vec<usize>> = Vec::with_capacity(pc);
        for p in 0..pc {
            all_orders.push(
                state
                    .rapier
                    .page_order(p)
                    .into_iter()
                    .filter(|&i| i != moved_id)
                    .collect(),
            );
        }
        let mut insert_at = match above {
            None => 0,
            Some(a) => all_orders[dest_page]
                .iter()
                .position(|&i| i == a)
                .map(|p| p + 1)
                .unwrap_or(all_orders[dest_page].len()),
        };

        // never insert above the title
        if insert_at == 0 {
            if let Some(&first_id) = all_orders[dest_page].first() {
                let first_is_title = inner
                    .blocks
                    .iter()
                    .find(|b| b.internal_id == first_id)
                    .map(|b| b.is_title)
                    .unwrap_or(false);
                if first_is_title {
                    insert_at = 1;
                }
            }
        }

        all_orders[dest_page].insert(insert_at, moved_id);

        if is_restore {
            if let Some(b) = inner.blocks.iter_mut().find(|b| b.internal_id == moved_id) {
                b.ghost = false;
            }
            leptos::logging::log!("vacuumed");
        }

        commit(&mut inner.blocks, &all_orders, &[moved_id]);
        release_pass(&mut inner.blocks);

        let dest_order = &all_orders[dest_page];
        let pos = dest_order.iter().position(|&i| i == moved_id).unwrap_or(0);
        let above_id = if pos > 0 {
            Some(dest_order[pos - 1])
        } else {
            None
        };
        let below_id = if pos + 1 < dest_order.len() {
            Some(dest_order[pos + 1])
        } else {
            None
        };

        let lookup = |inner: &super::box_store::Inner, id: usize| {
            inner
                .blocks
                .iter()
                .find(|b| b.internal_id == id)
                .map(|b| b.block_id.to_string())
        };
        let moved_str = lookup(&inner, moved_id).unwrap_or_default();
        let above_str = above_id.and_then(|id| lookup(&inner, id));
        let below_str = below_id.and_then(|id| lookup(&inner, id));

        let pids = state.current_page_ids.get_untracked();
        let from_str = pids.get(src).cloned().unwrap_or_default();
        let to_str = pids.get(dest_page).cloned().unwrap_or_default();

        Some((moved_str, from_str, to_str, above_str, below_str))
    })() else {
        return;
    };

    write_back(state);
    {
        let inner = state.store.borrow();
        rebuild_world(&state.rapier, &inner.blocks, pc);
    }

    if is_restore {
        state.stored.set(None);
    }

    on_move.run(MoveEvent {
        moved_block_id: moved_str,
        from_page_id: from_str,
        to_page_id: to_str,
        above: above_str,
        below: below_str,
    });
}

/// A whole group dragged by its header. `member_ids` is the group_start, the
/// children and the group_end, in page order.
pub fn apply_group_move(
    state: &BlackBoxState,
    member_ids: Vec<usize>,
    dest_page: usize,
    above: Option<usize>,
    on_move_group: Callback<MoveGroupEvent>,
) {
    let pc = state.page_count.get_untracked();
    let Some(src) = (0..pc).find(|&p| state.rapier.page_order(p).contains(&member_ids[0])) else {
        return;
    };
    let members: std::collections::HashSet<usize> = member_ids.iter().copied().collect();

    let Some((member_strs, from_str, to_str, above_str, below_str)) = (|| {
        let mut inner = state.store.borrow_mut();

        let mut all_orders: Vec<Vec<usize>> = Vec::with_capacity(pc);
        for p in 0..pc {
            all_orders.push(
                state
                    .rapier
                    .page_order(p)
                    .into_iter()
                    .filter(|i| !members.contains(i))
                    .collect(),
            );
        }
        let mut insert_at = match above {
            None => 0,
            Some(a) => all_orders[dest_page]
                .iter()
                .position(|&i| i == a)
                .map(|p| p + 1)
                .unwrap_or(all_orders[dest_page].len()),
        };
        if insert_at == 0 {
            if let Some(&first_id) = all_orders[dest_page].first() {
                let first_is_title = inner
                    .blocks
                    .iter()
                    .find(|b| b.internal_id == first_id)
                    .map(|b| b.is_title)
                    .unwrap_or(false);
                if first_is_title {
                    insert_at = 1;
                }
            }
        }
        for (offset, id) in member_ids.iter().enumerate() {
            all_orders[dest_page].insert(insert_at + offset, *id);
        }

        let snap_ids: Vec<usize> = member_ids.clone();
        commit(&mut inner.blocks, &all_orders, &snap_ids);
        release_pass(&mut inner.blocks);

        let dest_order = &all_orders[dest_page];
        let pos = dest_order
            .iter()
            .position(|&i| i == member_ids[0])
            .unwrap_or(0);
        let above_id = if pos > 0 {
            Some(dest_order[pos - 1])
        } else {
            None
        };
        let below_id = dest_order
            .get(pos + member_ids.len())
            .copied();

        let lookup = |inner: &super::box_store::Inner, id: usize| {
            inner
                .blocks
                .iter()
                .find(|b| b.internal_id == id)
                .map(|b| b.block_id.to_string())
        };
        let member_strs: Vec<String> = member_ids
            .iter()
            .filter_map(|id| lookup(&inner, *id))
            .collect();
        let above_str = above_id.and_then(|id| lookup(&inner, id));
        let below_str = below_id.and_then(|id| lookup(&inner, id));

        let pids = state.current_page_ids.get_untracked();
        let from_str = pids.get(src).cloned().unwrap_or_default();
        let to_str = pids.get(dest_page).cloned().unwrap_or_default();

        Some((member_strs, from_str, to_str, above_str, below_str))
    })() else {
        return;
    };

    write_back(state);
    {
        let inner = state.store.borrow();
        rebuild_world(&state.rapier, &inner.blocks, pc);
    }

    on_move_group.run(MoveGroupEvent {
        moved_block_ids: member_strs,
        from_page_id: from_str,
        to_page_id: to_str,
        above: above_str,
        below: below_str,
    });
}
