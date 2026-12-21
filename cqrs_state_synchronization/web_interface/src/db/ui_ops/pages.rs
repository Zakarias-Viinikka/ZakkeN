use data_builder_for_operations_that_need_to_be_correct::{
    change_main_menu_status as build_change_main_menu_status, create_page,
    disable_page as build_disable_page, enable_page as build_enable_page,
};
use error_stuff::CqrsErr;
use leptos::prelude::Update;
use executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::{
    change_main_menu_status_requires_three_db_actions, disabled_page_requires_three_db_actions,
    enabled_page_requires_three_db_actions, insert_page_requires_three_db_inserts,
};

use crate::complex_state::batcher_handle;
use crate::db::cached_ids::{current_session_id, current_user_id};
use crate::db::main_send_unsent_love_letters::main_send_unsent_love_letters;
use crate::db::reads_wrapper::blocks::get_existing_blocks_for_page;
use crate::db::reads_wrapper::pages::{
    get_page_is_disabled, get_yrs_unblobbed, is_main_menu_page,
};
use crate::db::writes::edit_title_for_page;
use crate::get_time;

pub async fn create_new_main_menu_page() -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let session_id = current_session_id();
        let everything = create_page(true, session_id.clone())?;
        let title_block_id = everything
            .blocks_to_insert
            .title_block
            .my_id_as_given_by_yrs
            .clone();
        let page_id = everything.page_to_insert.page_id.clone();
        insert_page_requires_three_db_inserts(everything).await?;

        let yrs = get_yrs_unblobbed(page_id, current_user_id(), get_time()).await?;
        edit_title_for_page(yrs, title_block_id, "title".to_string(), session_id).await?;
        Ok(())
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}

/// A new page with the given title. Returns its page id.
///
/// `is_main_menu_page` decides whether the page's title block is marked
/// `is_part_of_main_menu_page`, which is what `get_all_menu_pages` filters on.
/// The menu's new-page button passes `true`; a page being created only so a link
/// can point at it passes `false` and stays out of the menu.
pub async fn create_new_page(title: String, is_main_menu_page: bool) -> Result<String, CqrsErr> {
    let page_id = batcher_handle::run_exclusive(|| async move {
        let session_id = current_session_id();
        let everything = create_page(is_main_menu_page, session_id.clone())?;
        let title_block_id = everything
            .blocks_to_insert
            .title_block
            .my_id_as_given_by_yrs
            .clone();
        let page_id = everything.page_to_insert.page_id.clone();
        insert_page_requires_three_db_inserts(everything).await?;

        let yrs = get_yrs_unblobbed(page_id.clone(), current_user_id(), get_time()).await?;
        edit_title_for_page(yrs, title_block_id, title, session_id).await?;
        Ok(page_id)
    })
    .await?;
    // The menu refetches on MENU_TICK. Without this a page created from the menu
    // is missing from the list until something else bumps it.
    crate::owner_of_interacting_with_server::MENU_TICK.update(|n| *n = n.wrapping_add(1));
    main_send_unsent_love_letters();
    Ok(page_id)
}

/// Rewrites the page's title block to `new_title`, the same way an edit to
/// the title row in the open page does: one diff against the page's yrs doc.
pub async fn edit_title(page_id: String, new_title: String) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let session_id = current_session_id();
        let title_block_id = get_existing_blocks_for_page(page_id.clone())
            .await
            .map_err(CqrsErr::DbErrorContainer)?
            .into_iter()
            .find(|b| b.is_title)
            .map(|b| b.block_id)
            .ok_or_else(|| {
                CqrsErr::DbErrorContainer(protocol::error::DbError::IllegalInput(format!(
                    "page {page_id} has no title block"
                )))
            })?;
        let yrs = get_yrs_unblobbed(page_id, current_user_id(), get_time()).await?;
        edit_title_for_page(yrs, title_block_id, new_title, session_id).await?;
        Ok(())
    })
    .await?;
    crate::owner_of_interacting_with_server::MENU_TICK.update(|n| *n = n.wrapping_add(1));
    main_send_unsent_love_letters();
    Ok(())
}

pub async fn enable_page(page_id: String, session_id: String) -> Result<(), CqrsErr> {
    let should_kick = batcher_handle::run_exclusive(|| async move {
        if !get_page_is_disabled(page_id.clone()).await? {
            return Ok(false);
        }
        let everything = build_enable_page(page_id, session_id)?;
        enabled_page_requires_three_db_actions(everything).await?;
        Ok(true)
    })
    .await?;
    if should_kick {
        crate::owner_of_interacting_with_server::MENU_TICK.update(|n| *n = n.wrapping_add(1));
        main_send_unsent_love_letters();
    }
    Ok(())
}

/// main menu status is not yrs data, it is stored only in every_block_in_existence
/// and a column on the pages table, and whoever wrote it last decides the value.
pub async fn change_main_menu_status(
    page_id: String,
    in_main_menu: bool,
    session_id: String,
) -> Result<(), CqrsErr> {
    let should_kick = batcher_handle::run_exclusive(|| async move {
        if is_main_menu_page(page_id.clone()).await? == in_main_menu {
            return Ok(false);
        }
        let everything = build_change_main_menu_status(page_id, in_main_menu, session_id)?;
        change_main_menu_status_requires_three_db_actions(everything).await?;
        Ok(true)
    })
    .await?;
    if should_kick {
        crate::owner_of_interacting_with_server::MENU_TICK.update(|n| *n = n.wrapping_add(1));
        main_send_unsent_love_letters();
    }
    Ok(())
}

/// Stores a page's embedding bytes in its `vec_embed` column. Derived data,
/// so it is not sent to the server and the menu is not bumped.
pub async fn update_vec_embed(page_id: String, vec_embed: Vec<u8>) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::set_column_where(
            client_table_blueprints::tbl_pages::TABLE_NAME,
            client_table_blueprints::tbl_pages::PAGE_ID.name,
            page_id,
            client_table_blueprints::tbl_pages::VEC_EMBED.name,
            protocol::row_col::Col::Blob(vec_embed),
        )
        .await
    })
    .await
}

pub async fn disable_page(page_id: String, session_id: String) -> Result<(), CqrsErr> {
    let should_kick = batcher_handle::run_exclusive(|| async move {
        if get_page_is_disabled(page_id.clone()).await? {
            return Ok(false);
        }
        let everything = build_disable_page(page_id, session_id)?;
        disabled_page_requires_three_db_actions(everything).await?;
        Ok(true)
    })
    .await?;
    if should_kick {
        main_send_unsent_love_letters();
    }
    Ok(())
}
