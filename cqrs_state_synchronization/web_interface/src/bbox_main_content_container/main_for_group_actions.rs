//! Group actions driven from the special menu and from row operations.
//!
//! Creating a group is two new rows inserted by one `ui_ops::create_group`
//! (one transaction, one love letter carrying both ids). Removing it is one
//! `ui_ops::remove_group`. The emptied-group cleanup runs right after any op
//! that took the last child out, on the device where the user acted.
use leptos::prelude::*;
use leptos::task::spawn_local;
use my_yrs_lib::yrs_wrapper::PositionToInsert;

use crate::complex_state::{Block, focus};
use crate::db::cached_ids::current_session_id;
use crate::group_structure::{
    RowKind, group_end_meta, group_is_empty, group_span_containing, group_spans, group_start_meta,
    kind_of, range_touches_existing_group,
};
use crate::leptos_components::small_components::popup::show_popup;
use crate::new_local_block_id::new_local_block_id;
use crate::page_state::OpenPages;

use super::marker_state::MarkerState;

/// Group the blocks between the two text markers. Refuses with a popup when
/// the range touches an existing group, and ignores the page title.
pub fn main_for_grouping_the_marker_selection(open: OpenPages, state: MarkerState) {
    let Some(segments) = state.selection_segments() else {
        show_popup("Place both markers first.");
        return;
    };
    let rows: Vec<Block> = state.blocks.get_untracked();
    let range_indices: Vec<usize> = segments
        .iter()
        .filter_map(|s| rows.iter().position(|b| b.block_id == s.block_id))
        .filter(|&i| !rows[i].is_title)
        .collect();
    let (Some(&first_idx), Some(&last_idx)) = (range_indices.first(), range_indices.last()) else {
        show_popup("Nothing to group.");
        return;
    };
    if range_touches_existing_group(&rows, first_idx, last_idx) {
        show_popup("Cannot group: the range touches an existing group.");
        return;
    }
    let Some((boss, page)) = open.page_and_boss_for_block(&rows[first_idx].block_id) else {
        leptos::logging::error!(
            "err_msg=no page/boss for the first block of the range, \
             method=main_for_grouping_the_marker_selection, \
             file=bbox_drag_reorder_container/main_for_group_actions.rs"
        );
        return;
    };

    let group_start_block_id = new_local_block_id();
    let group_end_block_id = new_local_block_id();
    let group_id = group_start_block_id.clone();
    let start_meta = group_start_meta(&group_id, false);
    let end_meta = group_end_meta(&group_id);

    let start_position = PositionToInsert::Between {
        block_id_of_above: first_idx.checked_sub(1).map(|i| rows[i].block_id.clone()),
        block_id_of_below: Some(rows[first_idx].block_id.clone()),
    };
    let end_position = PositionToInsert::Between {
        block_id_of_above: Some(rows[last_idx].block_id.clone()),
        block_id_of_below: rows.get(last_idx + 1).map(|b| b.block_id.clone()),
    };
    let page_id = page.page_id.get_untracked();
    let session_id = current_session_id();

    spawn_local(async move {
        if let Err(e) = crate::db::ui_ops::create_group(
            boss,
            group_start_block_id.clone(),
            group_end_block_id.clone(),
            start_position,
            end_position,
            start_meta.clone(),
            end_meta.clone(),
            session_id,
        )
        .await
        {
            leptos::logging::error!("create group failed: {:?}", e);
            show_popup(format!("create group failed: {e:?}"));
            return;
        }
        page.blocks.update(|rows| {
            let Some(first_idx) = rows.iter().position(|b| b.block_id == segments[0].block_id)
            else {
                return;
            };
            let Some(last_idx) = rows
                .iter()
                .position(|b| b.block_id == segments[segments.len() - 1].block_id)
            else {
                return;
            };
            let start_row = Block {
                block_id: group_start_block_id,
                page_id: page_id.clone(),
                content: String::new(),
                is_title: false,
                meta: start_meta,
            };
            let end_row = Block {
                block_id: group_end_block_id,
                page_id,
                content: String::new(),
                is_title: false,
                meta: end_meta,
            };
            rows.insert(last_idx + 1, end_row);
            rows.insert(first_idx, start_row);
        });
        state.marker1.set(None);
        state.marker2.set(None);
    });
}

/// Remove the group whose area contains the caret's block, if any.
pub fn main_for_deleting_the_group_at_caret(
    open: OpenPages,
    last_edit: crate::bbox_main_content_container::shared_internally::LastEditInfo,
) {
    if last_edit.block_id.is_empty() {
        show_popup("Click into a block first.");
        return;
    }
    let Some((boss, page)) = open.page_and_boss_for_block(&last_edit.block_id) else {
        show_popup("Click into a block first.");
        return;
    };
    let rows = page.blocks.get_untracked();
    let Some(idx) = rows.iter().position(|b| b.block_id == last_edit.block_id) else {
        show_popup("Click into a block first.");
        return;
    };
    let Some(span) = group_span_containing(&rows, idx) else {
        show_popup("The caret is not inside a group.");
        return;
    };
    let start_id = rows[span.start_idx].block_id.clone();
    let end_id = rows[span.end_idx].block_id.clone();
    let session_id = current_session_id();

    spawn_local(async move {
        if let Err(e) =
            crate::db::ui_ops::remove_group(boss, start_id.clone(), end_id.clone(), session_id)
                .await
        {
            leptos::logging::error!("remove group failed: {:?}", e);
            show_popup(format!("remove group failed: {e:?}"));
            return;
        }
        page.blocks.update(|rows| {
            rows.retain(|b| b.block_id != start_id && b.block_id != end_id);
        });
        focus::stay();
    });
}

/// After an op that may have emptied a group (last child deleted, merged out
/// or dragged out): if the group has no children left and its group_start text
/// was emptied too, remove the two group rows. Run on the device where the
/// user acted, not as a reaction to received letters.
pub fn main_for_removing_emptied_group(page: crate::page_state::Page, session_id: String) {
    let Some(boss) = page.boss_of_yrs.get_untracked() else {
        return;
    };
    let rows = page.blocks.get_untracked();
    let emptied: Vec<(String, String)> = group_spans(&rows)
        .into_iter()
        .filter(|span| group_is_empty(&rows, span))
        .map(|span| {
            (
                rows[span.start_idx].block_id.clone(),
                rows[span.end_idx].block_id.clone(),
            )
        })
        .collect();
    if emptied.is_empty() {
        return;
    }
    spawn_local(async move {
        for (start_id, end_id) in emptied {
            if let Err(e) = crate::db::ui_ops::remove_group(
                boss.clone(),
                start_id.clone(),
                end_id.clone(),
                session_id.clone(),
            )
            .await
            {
                leptos::logging::error!("emptied group removal failed: {:?}", e);
                show_popup(format!("removing an emptied group failed: {e:?}"));
                return;
            }
            page.blocks.update(|rows| {
                rows.retain(|b| b.block_id != start_id && b.block_id != end_id);
            });
        }
    });
}

/// Toggle the hidden state of the group whose start row was clicked.
pub fn main_for_toggling_group_hidden(
    open: OpenPages,
    group_start_block_id: String,
    currently_hidden: bool,
) {
    let Some((boss, page)) = open.page_and_boss_for_block(&group_start_block_id) else {
        return;
    };
    let rows = page.blocks.get_untracked();
    let Some(row) = rows.iter().find(|b| b.block_id == group_start_block_id) else {
        return;
    };
    let RowKind::GroupStart { group_id, .. } = kind_of(row) else {
        return;
    };
    let new_meta = group_start_meta(&group_id, !currently_hidden);
    let session_id = current_session_id();
    let new_meta_for_row = new_meta.clone();

    spawn_local(async move {
        if let Err(e) = crate::db::ui_ops::set_block_meta(
            boss,
            group_start_block_id.clone(),
            new_meta,
            session_id,
        )
        .await
        {
            leptos::logging::error!("toggle group failed: {:?}", e);
            show_popup(format!("toggle group failed: {e:?}"));
            return;
        }
        page.blocks.update(|rows| {
            if let Some(row) = rows.iter_mut().find(|b| b.block_id == group_start_block_id) {
                row.meta = new_meta_for_row;
            }
        });
    });
}
