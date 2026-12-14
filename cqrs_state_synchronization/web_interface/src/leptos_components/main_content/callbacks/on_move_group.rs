use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::bbox_drag_reorder_container::{MoveEvent, MoveGroupEvent};
use crate::complex_state::BlockRow;
use crate::db::cached_ids::current_session_id;
use crate::leptos_components::small_components::popup::show_popup;
use crate::page_state::{OpenPages, Page};

pub fn install(open: OpenPages) -> Callback<MoveGroupEvent> {
    Callback::new(move |ev: MoveGroupEvent| {
        let session_id = current_session_id();

        if ev.from_page_id == ev.to_page_id {
            let Some(boss) = open.boss_for_page(&ev.to_page_id) else {
                show_popup(format!(
                    "move group failed: no open page with id {}",
                    ev.to_page_id
                ));
                return;
            };
            if let Some(page) = open.page_by_id(&ev.to_page_id) {
                reorder_rows(
                    &page,
                    &ev.moved_block_ids,
                    ev.above.as_deref(),
                    ev.below.as_deref(),
                    &ev.to_page_id,
                );
            }
            spawn_local(async move {
                if let Err(e) = crate::db::ui_ops::move_group(
                    boss,
                    ev.moved_block_ids,
                    ev.above,
                    ev.below,
                    session_id,
                )
                .await
                {
                    leptos::logging::error!("move group failed: {:?}", e);
                    show_popup(format!("move group failed: {e:?}"));
                }
            });
            return;
        }

        let old_boss = open.boss_for_page(&ev.from_page_id);
        let new_boss = open.boss_for_page(&ev.to_page_id);
        let (Some(old_boss), Some(new_boss)) = (old_boss, new_boss) else {
            show_popup(format!(
                "move group to another page failed: no open page with id {} or {}",
                ev.from_page_id, ev.to_page_id
            ));
            return;
        };
        let (Some(from_page), Some(to_page)) = (
            open.page_by_id(&ev.from_page_id),
            open.page_by_id(&ev.to_page_id),
        ) else {
            return;
        };
        move_rows_between_pages(
            &from_page,
            &to_page,
            &ev.moved_block_ids,
            ev.above.as_deref(),
            ev.below.as_deref(),
            &ev.to_page_id,
        );

        spawn_local(async move {
            if let Err(e) = crate::db::ui_ops::move_group_to_another_page(
                old_boss,
                new_boss,
                ev.moved_block_ids,
                ev.above,
                ev.below,
                session_id,
            )
            .await
            {
                leptos::logging::error!("move group to another page failed: {:?}", e);
                show_popup(format!("move group to another page failed: {e:?}"));
            }
        });
    })
}

/// Where the moved rows land inside `rows`, which no longer contains them.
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
    moved_ids: &[String],
    above: Option<&str>,
    below: Option<&str>,
    to_page_id: &str,
) {
    page.blocks.update(|rows| {
        let mut taken: Vec<BlockRow> = Vec::new();
        rows.retain(|b| {
            if moved_ids.iter().any(|id| id == &b.block_id) {
                taken.push(b.clone());
                false
            } else {
                true
            }
        });
        if taken.is_empty() {
            return;
        }
        let position = insert_position(rows, above, below);
        for (offset, mut row) in taken.into_iter().enumerate() {
            row.page_id = to_page_id.to_string();
            rows.insert(position + offset, row);
        }
    });
}

fn move_rows_between_pages(
    from_page: &Page,
    to_page: &Page,
    moved_ids: &[String],
    above: Option<&str>,
    below: Option<&str>,
    to_page_id: &str,
) {
    let mut taken: Vec<BlockRow> = Vec::new();
    from_page.blocks.update(|rows| {
        rows.retain(|b| {
            if moved_ids.iter().any(|id| id == &b.block_id) {
                taken.push(b.clone());
                false
            } else {
                true
            }
        });
    });
    if taken.is_empty() {
        leptos::logging::error!(
            "on_move_group: none of the moved blocks are in the rows of the page they were dragged from"
        );
        return;
    }
    to_page.blocks.update(|rows| {
        let position = insert_position(rows, above, below);
        for (offset, mut row) in taken.into_iter().enumerate() {
            row.page_id = to_page_id.to_string();
            rows.insert(position + offset, row);
        }
    });
}

/// After a single block is dragged: `from_page` may now hold a group whose
/// last child left. `open` is kept to clean the emptied group from the page
/// the block came from.
pub fn remove_emptied_group_on_from_page(open: OpenPages, ev: &MoveEvent, session_id: String) {
    let Some(from_page) = open.page_by_id(&ev.from_page_id) else {
        return;
    };
    crate::bbox_drag_reorder_container::main_for_removing_emptied_group(from_page, session_id);
}
