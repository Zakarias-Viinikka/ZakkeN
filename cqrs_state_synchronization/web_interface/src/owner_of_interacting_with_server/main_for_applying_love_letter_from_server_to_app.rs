use std::sync::Arc;

use data_builder_for_operations_that_need_to_be_correct::{
    edit_existing_page, disable_page_from_received_letter, enable_page_from_received_letter, create_page_from_received_snapshot,
    change_main_menu_status_from_received_letter, EveryBlockInExistenceInsertCtx,
};
use error_stuff::CqrsErr;
use executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::{
    create_page_from_received_snapshot_requires_db_actions,
    disable_page_from_received_letter_requires_db_actions,
    enable_page_from_received_letter_requires_db_actions,
    edit_existing_page_requires_db_actions,
    change_main_menu_status_from_received_letter_requires_db_actions,
    add_every_block_rows_from_received_letter, edit_every_block_row_from_received_letter, move_every_block_rows_from_received_letter, remove_every_block_rows_from_received_letter,
    make_every_block_rows_match_received_page,
};
use leptos::prelude::{GetUntracked, Set};
use love_letter::LoveLetter;
use my_yrs_lib::BossOfYrs;
use protocol::error::DbError;

use crate::complex_state::{Block, batcher_handle};
use crate::db::cached_ids::{self, try_current_user_id};
use crate::diff::check_diff::{BlockFromYrsDoc, read_blocks_from_yrs_doc};
use crate::db::reads_wrapper::blocks::get_existing_blocks_for_page;
use crate::db::reads_wrapper::pages as reads_pages;
use crate::owner_of_interacting_with_server::background_pages;
use crate::page_state::OpenPages;

pub enum ApplyError {
    UnknownPage(String),
    Gated,
    Fatal(CqrsErr),
}

impl From<DbError> for ApplyError {
    fn from(e: DbError) -> Self {
        ApplyError::Fatal(CqrsErr::DbErrorContainer(e))
    }
}

impl From<CqrsErr> for ApplyError {
    fn from(e: CqrsErr) -> Self {
        ApplyError::Fatal(e)
    }
}

pub struct ApplyOutcome {
    pub page_id: String,
    pub changed: bool,
}

pub async fn apply_letter(open: OpenPages, letter: LoveLetter) -> Result<ApplyOutcome, ApplyError> {
    if !crate::owner_of_interacting_with_server::sync_may_run() {
        return Err(ApplyError::Gated);
    }
    match letter {
        LoveLetter::CreateNewPage {
            page_id,
            is_main_menu_page,
            snapshot_of_edit,
        } => {
            let exists = reads_pages::page_exists(page_id.clone()).await?;
            if exists {
                apply_blob(open, page_id, snapshot_of_edit, ChangeToEveryBlockInExistence::WholePage).await
            } else {
                apply_new_page(open, page_id, is_main_menu_page, snapshot_of_edit).await
            }
        }
        LoveLetter::EditBlock {
            block_id,
            target_page_id,
            snapshot_of_edit,
            ..
        } => {
            let change = ChangeToEveryBlockInExistence::Edit(block_id);
            apply_blob(open, target_page_id, snapshot_of_edit, change).await
        }
        LoveLetter::CreateNewBlock {
            target_page_id,
            snapshot_of_edit,
            ..
        } => apply_blob(open, target_page_id, snapshot_of_edit, ChangeToEveryBlockInExistence::Add(None)).await,
        LoveLetter::CreateNewBlockWithId {
            block_id,
            target_page_id,
            snapshot_of_edit,
            ..
        } => {
            let change = ChangeToEveryBlockInExistence::Add(Some(vec![block_id]));
            apply_blob(open, target_page_id, snapshot_of_edit, change).await
        }
        LoveLetter::CreateGroup {
            group_start_block_id,
            group_end_block_id,
            target_page_id,
            snapshot_of_edit,
        } => {
            let change = ChangeToEveryBlockInExistence::Add(Some(vec![group_start_block_id, group_end_block_id]));
            apply_blob(open, target_page_id, snapshot_of_edit, change).await
        }
        LoveLetter::RemoveBlock {
            block_id,
            target_page_id,
            snapshot_of_edit,
        } => {
            let change = ChangeToEveryBlockInExistence::Remove(vec![block_id]);
            apply_blob(open, target_page_id, snapshot_of_edit, change).await
        }
        LoveLetter::RemoveGroup {
            group_start_block_id,
            group_end_block_id,
            target_page_id,
            snapshot_of_edit,
        } => {
            let change = ChangeToEveryBlockInExistence::Remove(vec![group_start_block_id, group_end_block_id]);
            apply_blob(open, target_page_id, snapshot_of_edit, change).await
        }
        LoveLetter::MoveBlock {
            block_id,
            target_page_id,
            snapshot_of_edit,
            ..
        } => {
            let change = ChangeToEveryBlockInExistence::Move(vec![block_id]);
            apply_blob(open, target_page_id, snapshot_of_edit, change).await
        }
        LoveLetter::MoveGroup {
            block_ids,
            target_page_id,
            snapshot_of_edit,
        } => {
            let change = ChangeToEveryBlockInExistence::Move(block_ids);
            apply_blob(open, target_page_id, snapshot_of_edit, change).await
        }
        LoveLetter::DisablePage { page_id } => {
            apply_page_disabled_change(open, page_id, true).await
        }
        LoveLetter::EnablePage { page_id } => {
            apply_page_disabled_change(open, page_id, false).await
        }
        LoveLetter::ChangeMainMenuStatus {
            page_id,
            is_main_menu_page,
        } => apply_main_menu_status_change(page_id, is_main_menu_page).await,
    }
}

async fn apply_main_menu_status_change(
    page_id: String,
    is_main_menu_page: bool,
) -> Result<ApplyOutcome, ApplyError> {
    let exists = reads_pages::page_exists(page_id.clone()).await?;
    if !exists {
        return Err(ApplyError::UnknownPage(page_id));
    }

    let pid_for_plan = page_id.clone();
    let result = batcher_handle::run_exclusive(move || async move {
        if !crate::owner_of_interacting_with_server::sync_may_run() {
            return Ok(None);
        }
        let ctx = change_main_menu_status_from_received_letter(pid_for_plan, is_main_menu_page)?;
        change_main_menu_status_from_received_letter_requires_db_actions(ctx).await?;
        Ok(Some(()))
    })
    .await?;
    if result.is_none() {
        return Err(ApplyError::Gated);
    }

    Ok(ApplyOutcome {
        page_id,
        changed: true,
    })
}

/// What a letter changed, so `every_block_in_existence` can be updated to match.
enum ChangeToEveryBlockInExistence {
    Edit(String),
    /// `None` when the letter doesn't name the new block.
    Add(Option<Vec<String>>),
    Remove(Vec<String>),
    Move(Vec<String>),
    /// The whole page arrived again.
    WholePage,
}

fn yrs_blocks_to_every_block_rows(
    blocks: &[BlockFromYrsDoc],
    page_id: &str,
    is_main_menu_page: bool,
) -> Vec<EveryBlockInExistenceInsertCtx> {
    blocks
        .iter()
        .map(|b| EveryBlockInExistenceInsertCtx {
            my_id_as_given_by_yrs: b.block_id.clone(),
            content: b.content.clone(),
            id_of_page_i_belong_to: page_id.to_string(),
            frac_position: b.frac_position.clone(),
            is_part_of_main_menu_page: is_main_menu_page,
            meta: b.meta.clone(),
        })
        .collect()
}

async fn apply_blob(
    open: OpenPages,
    page_id: String,
    snapshot_of_edit: Vec<u8>,
    change: ChangeToEveryBlockInExistence,
) -> Result<ApplyOutcome, ApplyError> {
    if !reads_pages::page_exists(page_id.clone()).await? {
        return Err(ApplyError::UnknownPage(page_id));
    }

    let is_main_menu_page = reads_pages::is_main_menu_page(page_id.clone()).await?;

    let pid_for_plan = page_id.clone();
    let pid_for_refresh = page_id.clone();
    let pid_for_recovery = page_id.clone();
    let pid_for_doc = page_id.clone();
    let changed_opt = batcher_handle::run_exclusive(move || async move {
        if !crate::owner_of_interacting_with_server::sync_may_run() {
            return Ok(None);
        }
        // Picked in here because run_exclusive has flushed the batcher, so
        // the stored blob is up to date.
        let open_doc = open.boss_for_page(&pid_for_doc);
        let is_background = open_doc.is_none();
        let boss = match open_doc {
            Some(doc) => doc,
            None => background_pages::take_or_load(&pid_for_doc).await?,
        };
        // Lock editing for the whole merge. `build_merge_blob` mutates the page's
        // yrs doc in place, so a failure after it leaves the doc holding a merge
        // the db never got. The recovery below throws that doc away and rebuilds
        // from the db, and that cannot run under a keystroke: typing writes
        // `page.blocks` synchronously, so a rebuild would drop the character and
        // the queued diff would then apply to text it was not computed for.
        crate::complex_state::editing_lock::plexset_editing_locked(true);
        let result = async {
            let ctx = edit_existing_page(
                pid_for_plan.clone(),
                snapshot_of_edit,
                is_main_menu_page,
                boss.clone(),
            )?;
            let final_out = read_blocks_from_yrs_doc(&boss)?;
            let blocks = yrs_blocks_to_every_block_rows(&final_out, &pid_for_plan, is_main_menu_page);
            match change {
                ChangeToEveryBlockInExistence::Edit(id) => {
                    let every_block_update = edit_every_block_row_from_received_letter(blocks, id);
                    edit_existing_page_requires_db_actions(ctx, every_block_update).await?;
                }
                ChangeToEveryBlockInExistence::Move(ids) => {
                    let every_block_update = move_every_block_rows_from_received_letter(blocks, ids);
                    edit_existing_page_requires_db_actions(ctx, every_block_update).await?;
                }
                ChangeToEveryBlockInExistence::Remove(ids) => {
                    let every_block_update = remove_every_block_rows_from_received_letter(blocks, pid_for_plan, ids);
                    edit_existing_page_requires_db_actions(ctx, every_block_update).await?;
                }
                ChangeToEveryBlockInExistence::WholePage => {
                    let existing_ids = get_existing_blocks_for_page(pid_for_plan.clone())
                        .await
                        .map_err(CqrsErr::DbErrorContainer)?
                        .into_iter()
                        .map(|e| e.block_id)
                        .collect();
                    let every_block_update = make_every_block_rows_match_received_page(blocks, pid_for_plan, existing_ids);
                    edit_existing_page_requires_db_actions(ctx, every_block_update).await?;
                }
                ChangeToEveryBlockInExistence::Add(ids) => {
                    let existing_rows = get_existing_blocks_for_page(pid_for_plan)
                        .await
                        .map_err(CqrsErr::DbErrorContainer)?;
                    let missing = blocks
                        .iter()
                        .map(|b| b.my_id_as_given_by_yrs.clone())
                        .filter(|id| !existing_rows.iter().any(|e| &e.block_id == id))
                        .filter(|id| ids.as_ref().map_or(true, |wanted| wanted.contains(id)))
                        .collect();
                    let every_block_update = add_every_block_rows_from_received_letter(blocks, missing);
                    edit_existing_page_requires_db_actions(ctx, every_block_update).await?;
                }
            }
            Ok(Some(refresh_open_page_if_matches(
                open,
                &pid_for_refresh,
                final_out,
            )))
        }
        .await;
        crate::complex_state::editing_lock::plexset_editing_locked(false);
        if result.is_err() {
            // The merge may have landed in the open page's doc without reaching
            // the db. Drop that doc and let it be rebuilt from `pages.blobbed_page`
            // on the next read, so the page shows what is actually stored. The
            // user's own work is already in the db: `run_exclusive` flushes the
            // batcher before this runs. The letter is not acked either, so the
            // server still has it and redelivers.
            discard_the_open_pages_doc(&open, &pid_for_recovery, boss.clone());
        } else if is_background {
            // A failed apply never gets here, so its doc stays out of the cache.
            background_pages::keep(pid_for_recovery, boss).await;
        }
        result
    })
    .await?;

    let Some(changed) = changed_opt else {
        return Err(ApplyError::Gated);
    };
    Ok(ApplyOutcome { page_id, changed })
}

async fn apply_new_page(
    open: OpenPages,
    page_id: String,
    is_main_menu_page: bool,
    snapshot_of_edit: Vec<u8>,
) -> Result<ApplyOutcome, ApplyError> {
    let user_id = try_current_user_id()?;
    let time = crate::get_time();

    let pid_for_plan = page_id.clone();
    let final_blocks_opt = batcher_handle::run_exclusive(move || async move {
        if !crate::owner_of_interacting_with_server::sync_may_run() {
            return Ok(None);
        }
        let boss = Arc::new(
            my_yrs_lib::doc_from_snapshot(
                snapshot_of_edit.clone(),
                user_id.clone(),
                pid_for_plan.clone(),
                time.clone(),
            )
            .map_err(CqrsErr::YrsErrorContainer)?,
        );
        let ctx = create_page_from_received_snapshot(
            pid_for_plan.clone(),
            is_main_menu_page,
            snapshot_of_edit,
            user_id,
            time,
        )?;
        let final_out = read_blocks_from_yrs_doc(&boss)?;
        let blocks = yrs_blocks_to_every_block_rows(&final_out, &pid_for_plan, is_main_menu_page);
        create_page_from_received_snapshot_requires_db_actions(ctx, blocks).await?;
        Ok(Some(final_out))
    })
    .await?;

    let Some(final_blocks) = final_blocks_opt else {
        return Err(ApplyError::Gated);
    };
    let _ = refresh_open_page_if_matches(open, &page_id, final_blocks);
    Ok(ApplyOutcome {
        page_id,
        changed: true,
    })
}

/// Disable and enable are the same write with the flag flipped, so one function
/// serves both letters.
async fn apply_page_disabled_change(
    open: OpenPages,
    page_id: String,
    disabled: bool,
) -> Result<ApplyOutcome, ApplyError> {
    let exists = reads_pages::page_exists(page_id.clone()).await?;
    if !exists {
        return Err(ApplyError::UnknownPage(page_id));
    }

    let pid_for_plan = page_id.clone();
    let result = batcher_handle::run_exclusive(move || async move {
        if !crate::owner_of_interacting_with_server::sync_may_run() {
            return Ok(None);
        }
        if disabled {
            let ctx = disable_page_from_received_letter(pid_for_plan)?;
            disable_page_from_received_letter_requires_db_actions(ctx).await?;
        } else {
            let ctx = enable_page_from_received_letter(pid_for_plan)?;
            enable_page_from_received_letter_requires_db_actions(ctx).await?;
        }
        Ok(Some(()))
    })
    .await?;
    if result.is_none() {
        return Err(ApplyError::Gated);
    }

    if open.page1.page_id.get_untracked() == page_id {
        let message = if disabled {
            "This page was disabled from another client. You can keep working on it, but it won't appear in the menu anymore."
        } else {
            "This page was enabled from another client. It is back in the menu."
        };
        crate::leptos_components::small_components::popup::show_popup(message.to_string());
    }

    Ok(ApplyOutcome {
        page_id,
        changed: true,
    })
}

fn refresh_open_page_if_matches(
    open: OpenPages,
    page_id: &str,
    final_blocks: Vec<BlockFromYrsDoc>,
) -> bool {
    if open.page1.page_id.get_untracked() != page_id {
        return false;
    }
    let new_rows: Vec<Block> = final_blocks
        .into_iter()
        .map(|b| Block {
            block_id: b.block_id,
            page_id: page_id.to_string(),
            content: b.content,
            is_title: b.is_title,
            meta: b.meta,
        })
        .collect();
    let unchanged = {
        let current = open.page1.blocks.get_untracked();
        if current.len() != new_rows.len() {
            false
        } else {
            current.iter().zip(new_rows.iter()).all(|(a, b)| {
                a.block_id == b.block_id && a.content == b.content && a.meta == b.meta
            })
        }
    };
    if !unchanged {
        open.page1.blocks.set(new_rows);
        true
    } else {
        false
    }
}

pub(crate) async fn pick_boss_for_page(
    open: OpenPages,
    page_id: &str,
) -> Result<Option<Arc<BossOfYrs>>, CqrsErr> {
    if let Some(boss) = open.boss_for_page(page_id) {
        return Ok(Some(boss));
    }

    if !reads_pages::page_exists(page_id.to_string())
        .await
        .map_err(CqrsErr::DbErrorContainer)?
    {
        return Ok(None);
    }

    let user_id = cached_ids::try_current_user_id()?;
    let boss = reads_pages::get_yrs_unblobbed(page_id.to_string(), user_id, crate::get_time())
        .await
        .map_err(CqrsErr::DbErrorContainer)?;
    Ok(Some(boss))
}

/// Throw away the open page's in-memory yrs doc after a failed merge, so the
/// next read rebuilds it from `pages.blobbed_page`.
///
/// `build_merge_blob` merges into the doc before anything is written to the db.
/// When the db write then fails, the doc is ahead of what is stored: it holds a
/// merge that no other client has and that a reload would not show. Dropping the
/// doc is enough to undo that, because every read path goes through
/// `pick_boss_for_page`, which rebuilds from the db when `boss_of_yrs` is `None`.
///
/// Only the doc is dropped, not `page.blocks`. The rows on screen are rebuilt the
/// next time something reads the page, and they describe the db's state, which is
/// the correct one. Nothing else is touched, so a failure here leaves the page
/// exactly as broken as it was rather than more so.
///
/// `expected` is the doc the merge ran against. If the open page is no longer
/// holding that same doc, something already replaced it and there is nothing to
/// discard.
fn discard_the_open_pages_doc(open: &OpenPages, page_id: &str, expected: Arc<BossOfYrs>) {
    static ALREADY_SHOWN: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

    let Some(page) = open.page_by_id(page_id) else {
        // Not the open page, so the doc that was merged into was a throwaway
        // built from the letter and dropped when this function returned.
        return;
    };
    let Some(current) = page.boss_of_yrs.get_untracked() else {
        return;
    };
    if !Arc::ptr_eq(&current, &expected) {
        return;
    }
    page.boss_of_yrs.set(None);

    leptos::logging::error!(
        "apply_letter (owner_of_interacting_with_server/main_for_applying_love_letter_from_server_to_app.rs): \
         the merge into page {page_id} failed after it had already been applied to the open page's \
         doc. The doc was discarded and will be rebuilt from the db."
    );

    let already_shown = ALREADY_SHOWN.swap(true, std::sync::atomic::Ordering::Relaxed);
    if !already_shown {
        crate::leptos_components::small_components::popup::show_popup_as(
            crate::leptos_components::small_components::popup::PopupKind::Error,
            "Something broke while applying an edit from another device, and it wasn't supposed to.\n\n\
             Your own typing is saved. The edit that failed was dropped from this window and the \
             page has been put back to what is stored, so you are not looking at anything that \
             only existed here.\n\n\
             The server still has that edit, so it will arrive again. If this keeps happening, \
             reloading the page is the safe move and you will not lose anything by it.\n\n\
             What to report\n\
             - that you saw this popup\n\
             - what was being edited on the other device\n\
             - whether the page looked wrong before you reloaded\n\n\
             The details are in the browser console."
                .to_string(),
        );
    }
}
