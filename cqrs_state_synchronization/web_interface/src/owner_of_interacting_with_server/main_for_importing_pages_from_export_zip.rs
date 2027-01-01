//! Caller pov: replace everything in the local db with the pages from an
//! export zip on the server's disk, then go lonewolf.
//!
//! Local only. No love letters are left behind, because the imported pages
//! are new docs that share no history with the server's copies. The wipe and
//! every page write happen in one transaction, so a failed request midway
//! leaves the old data untouched.
//!
//! Each imported page is built the same way a user builds one: the normal
//! create-page op, then the normal edit and add-block ops for its blocks. The
//! page id and block ids from the export are not kept; `create_page` and
//! `add_block` mint fresh ones.

use std::sync::Arc;

use client_table_blueprints::{
    tbl_client_love_letter, tbl_every_block_in_existence, tbl_pages, tbl_seen_server_letters,
};
use data_builder_for_operations_that_need_to_be_correct::{
    add_block as build_add_block, create_page, delete_block as build_delete_block,
    edit_block_meta as build_edit_block_meta,
};
use error_stuff::CqrsErr;
use executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::{
    add_block_requires_three_db_actions, delete_block_requires_three_db_actions,
    edit_block_meta_requires_three_db_actions, insert_page_requires_three_db_inserts,
    run_in_transaction,
};
use leptos::prelude::Update;
use my_yrs_lib::BossOfYrs;
use my_yrs_lib::yrs_wrapper::PositionToInsert;
use server_protocol::{ImportedPage, ServErr};

use super::import_requests::fetch_import_pages;
use crate::db::cached_ids::{current_session_id, current_user_id};
use crate::db::dev_actions::{enter_lone_wolf, wipe_tables};
use crate::db::reads_wrapper::pages::get_yrs_unblobbed;
use crate::db::write_lock::WRITE_LOCK;
use crate::db::writes::edit_title_for_page;
use crate::db::yrs_errors::yrs_error_at;
use crate::get_time;

const PAGES_PER_REQUEST: usize = 50;

pub async fn import_pages_from_export_zip(zip_path: String) -> Result<(), CqrsErr> {
    // write_lock.rs: flush before taking the lock, never while holding it.
    crate::complex_state::batcher_handle::flush_now().await?;

    let guard = WRITE_LOCK.acquire().await;
    run_in_transaction(|| async move {
        wipe_tables(&[
            tbl_pages::TABLE_NAME,
            tbl_every_block_in_existence::TABLE_NAME,
            tbl_client_love_letter::TABLE_NAME,
            tbl_seen_server_letters::TABLE_NAME,
        ])
        .await?;
        apply_every_page_of_the_zip(zip_path).await?;
        // The normal ops queue a love letter for every write. Import is
        // local only (these pages are new lineages and must not be sent), so
        // drop the letters those ops queued before committing.
        wipe_tables(&[tbl_client_love_letter::TABLE_NAME]).await
    })
    .await?;
    drop(guard);

    crate::owner_of_interacting_with_server::MENU_TICK.update(|n| *n = n.wrapping_add(1));
    enter_lone_wolf().await
}

async fn apply_every_page_of_the_zip(zip_path: String) -> Result<(), CqrsErr> {
    let user_id = current_user_id();
    let session_id = current_session_id();
    let mut after_page_id: Option<String> = None;
    loop {
        let reply = fetch_import_pages(zip_path.clone(), after_page_id.clone(), PAGES_PER_REQUEST)
            .await
            .map_err(cqrs_err_from_server_err)?;
        let has_more = reply.has_more;
        let Some(last_page_id) = reply.pages.last().map(|p| p.page_id.clone()) else {
            break;
        };
        for page in reply.pages {
            apply_one_imported_page(page, user_id.clone(), session_id.clone()).await?;
        }
        if !has_more {
            break;
        }
        after_page_id = Some(last_page_id);
    }
    Ok(())
}

async fn apply_one_imported_page(
    page: ImportedPage,
    user_id: String,
    session_id: String,
) -> Result<(), CqrsErr> {
    let mut blocks = page.blocks;
    blocks.sort_by_key(|b| b.frac_index);
    // A fact about the page, repeated on every block, so the first one will do.
    let is_main_menu_page = blocks.first().is_none_or(|b| b.is_main_menu_page);
    let mut imported = blocks.into_iter();

    let everything = create_page(is_main_menu_page, session_id.clone())?;
    let page_id = everything.page_to_insert.page_id.clone();
    let title_block_id = everything
        .blocks_to_insert
        .title_block
        .my_id_as_given_by_yrs
        .clone();
    let first_normal_block_id = everything
        .blocks_to_insert
        .normal_block
        .my_id_as_given_by_yrs
        .clone();
    insert_page_requires_three_db_inserts(everything).await?;

    let yrs = get_yrs_unblobbed(page_id, user_id, get_time()).await?;

    // create_page makes an empty title block and one empty normal block.
    // The first imported block goes into the title, the second into the
    // normal block, and every one after that is added at the end like a
    // user pressing Enter.
    let Some(title) = imported.next() else {
        delete_created_block(yrs.clone(), first_normal_block_id.clone(), session_id.clone())
            .await?;
        delete_created_block(yrs.clone(), title_block_id, session_id).await?;
        return Ok(());
    };
    edit_title_for_page(
        yrs.clone(),
        title_block_id.clone(),
        title.content,
        session_id.clone(),
    )
    .await?;
    set_block_meta(
        yrs.clone(),
        title_block_id,
        title.metadata,
        session_id.clone(),
    )
    .await?;

    match imported.next() {
        Some(block) => {
            edit_title_for_page(
                yrs.clone(),
                first_normal_block_id.clone(),
                block.content,
                session_id.clone(),
            )
            .await?;
            set_block_meta(
                yrs.clone(),
                first_normal_block_id,
                block.metadata,
                session_id.clone(),
            )
            .await?;
        }
        None => {
            delete_created_block(yrs.clone(), first_normal_block_id, session_id.clone()).await?;
        }
    }

    for block in imported {
        let ctx = build_add_block(
            yrs.clone(),
            block.content,
            block.metadata,
            PositionToInsert::AtEnd,
            true,
            session_id.clone(),
            None,
        )?;
        add_block_requires_three_db_actions(ctx).await?;
    }
    Ok(())
}

/// Replaces a block's meta through the normal meta-edit op. The blocks
/// create_page just made have empty meta, so an imported empty meta is a
/// no-op.
async fn set_block_meta(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    new_meta: String,
    session_id: String,
) -> Result<(), CqrsErr> {
    let Some(ctx) = build_edit_block_meta(yrs, block_id, new_meta, session_id)? else {
        return Ok(());
    };
    edit_block_meta_requires_three_db_actions(ctx).await
}

async fn delete_created_block(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    session_id: String,
) -> Result<(), CqrsErr> {
    let ctx = build_delete_block(yrs, block_id, session_id)?;
    delete_block_requires_three_db_actions(ctx).await
}

/// Stopgap: dressed as a yrs error because I haven't seen whether
/// CqrsErr has a server variant. If it does, swap it in here.
fn cqrs_err_from_server_err(e: ServErr) -> CqrsErr {
    yrs_error_at(
        format!("import: server refused a page request: {e:?}"),
        "apply_every_page_of_the_zip",
        file!(),
    )
    .into()
}