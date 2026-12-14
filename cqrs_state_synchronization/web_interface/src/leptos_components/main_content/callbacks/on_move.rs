use leptos::prelude::*;
use leptos::task::spawn_local;

use super::on_move_group::remove_emptied_group_on_from_page;

use crate::bbox_drag_reorder_container::MoveEvent;
use crate::complex_state::BlockRow;
use crate::db::cached_ids::current_session_id;
use crate::leptos_components::small_components::popup::show_popup;
use crate::page_state::{OpenPages, Page};

pub fn install(open: OpenPages) -> Callback<MoveEvent> {
    Callback::new(move |ev: MoveEvent| {
        let session_id = current_session_id();

        // The rows are reordered before the db work starts, not after. The drag
        // box's own boxes have already moved; if `page.blocks` still holds the
        // old order, the next `sync_from_props` — the next keystroke — sees a
        // different arrangement, the fast paths bail out and `full_rebuild`
        // snaps every block back to where it was before the drag. The db is
        // what makes the order survive a reload; the rows are what keeps the
        // screen agreeing with the drag.
        if ev.from_page_id == ev.to_page_id {
            let Some(boss) = open.boss_for_page(&ev.to_page_id) else {
                leptos::logging::error!(
                    "on_move: no boss for page {}",
                    ev.to_page_id,
                );
                show_popup(format!(
                    "move block failed: no open page with id {}",
                    ev.to_page_id
                ));
                return;
            };
            if let Some(page) = open.page_by_id(&ev.to_page_id) {
                reorder_rows(
                    &page,
                    &ev.moved_block_id,
                    ev.above.as_deref(),
                    ev.below.as_deref(),
                    &ev.to_page_id,
                );
            }
            remove_emptied_group_on_from_page(open, &ev, current_session_id());
            spawn_local(async move {
                if let Err(e) = crate::db::ui_ops::move_block(
                    boss,
                    ev.moved_block_id,
                    ev.above,
                    ev.below,
                    session_id,
                )
                .await
                {
                    leptos::logging::error!("move block failed: {:?}", e);
                    show_popup(format!("move block failed: {e:?}"));
                }
            });
            return;
        }

        let old_boss = open.boss_for_page(&ev.from_page_id);
        let new_boss = open.boss_for_page(&ev.to_page_id);
        let (Some(old_boss), Some(new_boss)) = (old_boss, new_boss) else {
            leptos::logging::error!(
                "on_move: no boss for page {} or {}",
                ev.from_page_id,
                ev.to_page_id,
            );
            show_popup(format!(
                "cross-page move failed: no open page with id {} or {}",
                ev.from_page_id, ev.to_page_id
            ));
            return;
        };

        let (Some(from_page), Some(to_page)) = (
            open.page_by_id(&ev.from_page_id),
            open.page_by_id(&ev.to_page_id),
        ) else {
            leptos::logging::error!(
                "on_move: no open page for {} or {}",
                ev.from_page_id,
                ev.to_page_id,
            );
            return;
        };
        move_row_between_pages(
            &from_page,
            &to_page,
            &ev.moved_block_id,
            ev.above.as_deref(),
            ev.below.as_deref(),
            &ev.to_page_id,
        );
        remove_emptied_group_on_from_page(open, &ev, current_session_id());

        spawn_local(async move {
            if let Err(e) = crate::db::ui_ops::move_block_to_another_page(
                old_boss,
                new_boss,
                ev.moved_block_id,
                ev.above,
                ev.below,
                session_id,
            )
            .await
            {
                leptos::logging::error!("move block to another page failed: {:?}", e);
                show_popup(format!("move block to another page failed: {e:?}"));
            }
        });
    })
}

/// Where the moved row lands inside `rows`, which no longer contains it.
///
/// The drag box reports the neighbours the block ended up between, so `above`
/// is "immediately before" and `below` is "immediately after". `above` wins
/// when both are present. The title is never moved, and nothing lands above
/// it: position 0 on a page whose first block is the title becomes 1.
fn insert_position(rows: &[BlockRow], above: Option<&str>, below: Option<&str>) -> usize {
    let mut position = match above {
        Some(above_id) => rows
            .iter()
            .position(|b| b.block_id == above_id)
            .map(|p| p + 1)
            .unwrap_or(rows.len()),
        None => match below {
            Some(below_id) => rows
                .iter()
                .position(|b| b.block_id == below_id)
                .unwrap_or(rows.len()),
            None => rows.len(),
        },
    };
    if position == 0 && rows.first().map(|b| b.is_title).unwrap_or(false) {
        position = 1;
    }
    position
}

fn reorder_rows(
    page: &Page,
    moved_id: &str,
    above: Option<&str>,
    below: Option<&str>,
    to_page_id: &str,
) {
    page.blocks.update(|rows| {
        let Some(idx) = rows.iter().position(|b| b.block_id == moved_id) else {
            return;
        };
        let mut row = rows.remove(idx);
        row.page_id = to_page_id.to_string();
        let position = insert_position(rows, above, below);
        rows.insert(position, row);
    });
}

fn move_row_between_pages(
    from_page: &Page,
    to_page: &Page,
    moved_id: &str,
    above: Option<&str>,
    below: Option<&str>,
    to_page_id: &str,
) {
    let mut taken: Option<BlockRow> = None;
    from_page.blocks.update(|rows| {
        if let Some(idx) = rows.iter().position(|b| b.block_id == moved_id) {
            taken = Some(rows.remove(idx));
        }
    });
    let Some(mut row) = taken else {
        leptos::logging::error!(
            "on_move: block {moved_id} not in the rows of the page it was dragged from"
        );
        return;
    };
    row.page_id = to_page_id.to_string();
    to_page.blocks.update(|rows| {
        let position = insert_position(rows, above, below);
        rows.insert(position, row);
    });
}
