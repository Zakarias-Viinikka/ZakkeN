//! Updates `every_block_in_existence` for changes received from the server.
//! `page` is every block of the merged page, in page order.

use client_table_blueprints::tbl_every_block_in_existence as tbl;
use data_builder_for_operations_that_need_to_be_correct::EveryBlockInExistenceInsertCtx as Block;
use error_stuff::CqrsErr;
use protocol::payload::{EditColInRowWhereIn, JoinType, SelectArgument, SelectArguments};
use protocol::row_col::Col;
use web_internal_db::db_helper;

use super::table_writes_internals::every_block::{delete_every_block_row, insert_block_row};

pub async fn edit_every_block_row_from_received_letter(page: Vec<Block>, id: String) -> Result<(), CqrsErr> {
    let Some(b) = page.into_iter().find(|b| b.my_id_as_given_by_yrs == id) else {
        return Ok(());
    };
    let page_id = b.id_of_page_i_belong_to;
    let key = tbl::MY_ID_AS_GIVEN_BY_YRS.name;
    set_on_page(&page_id, key, &id, tbl::CONTENT.name, b.content).await?;
    set_on_page(&page_id, key, &id, tbl::META.name, b.meta).await
}

pub async fn move_every_block_rows_from_received_letter(page: Vec<Block>, ids: Vec<String>) -> Result<(), CqrsErr> {
    for b in page.iter().filter(|b| ids.contains(&b.my_id_as_given_by_yrs)) {
        set_on_page(
            &b.id_of_page_i_belong_to,
            tbl::MY_ID_AS_GIVEN_BY_YRS.name,
            &b.my_id_as_given_by_yrs,
            tbl::FRAC_POSITION.name,
            b.frac_position.clone(),
        )
        .await?;
    }
    fix_title(&page).await
}

pub async fn remove_every_block_rows_from_received_letter(
    page: Vec<Block>,
    page_id: String,
    ids: Vec<String>,
) -> Result<(), CqrsErr> {
    for id in ids {
        delete_every_block_row(id, page_id.clone()).await?;
    }
    fix_title(&page).await
}

pub async fn add_every_block_rows_from_received_letter(page: Vec<Block>, ids: Vec<String>) -> Result<(), CqrsErr> {
    for b in page.iter().filter(|b| ids.contains(&b.my_id_as_given_by_yrs)) {
        insert_block_row(
            false,
            b.my_id_as_given_by_yrs.clone(),
            b.content.clone(),
            b.id_of_page_i_belong_to.clone(),
            b.frac_position.clone(),
            b.is_part_of_main_menu_page,
            b.meta.clone(),
        )
        .await?;
    }
    fix_title(&page).await
}

/// Marks the page's first block, and only it, as the title.
async fn fix_title(page: &[Block]) -> Result<(), CqrsErr> {
    let Some(first) = page.first() else {
        return Ok(());
    };
    let page_id = &first.id_of_page_i_belong_to;
    let id = &first.my_id_as_given_by_yrs;
    let title = tbl::IS_TITLE.name;
    let key = tbl::MY_ID_AS_GIVEN_BY_YRS.name;
    set_on_page(page_id, title, "true", title, "false".to_string()).await?;
    set_on_page(page_id, key, id, title, "true".to_string()).await?;
    set_on_page(
        page_id,
        key,
        id,
        tbl::IS_PART_OF_MAIN_MENU_PAGE.name,
        first.is_part_of_main_menu_page.to_string(),
    )
    .await
}

/// Sets one column on this page's entries where `key` equals `key_value`.
async fn set_on_page(
    page_id: &str,
    key: &str,
    key_value: &str,
    column: &str,
    value: String,
) -> Result<(), CqrsErr> {
    db_helper::edit_col_in_row_where(EditColInRowWhereIn {
        table_name: tbl::TABLE_NAME.to_string(),
        where_clause: SelectArguments::Two {
            first: SelectArgument::XEqualY {
                x: key.to_string(),
                y: key_value.to_string(),
            },
            join: JoinType::And,
            second: SelectArgument::XEqualY {
                x: tbl::ID_OF_PAGE_I_BELONG_TO.name.to_string(),
                y: page_id.to_string(),
            },
        },
        column: column.to_string(),
        new_value: Col::Text(value),
    })
    .await?;
    Ok(())
}

/// For a whole page received for a page web already has.
pub async fn make_every_block_rows_match_received_page(
    page: Vec<Block>,
    page_id: String,
    existing_ids: Vec<String>,
) -> Result<(), CqrsErr> {
    for id in &existing_ids {
        if !page.iter().any(|b| &b.my_id_as_given_by_yrs == id) {
            delete_every_block_row(id.clone(), page_id.clone()).await?;
        }
    }
    let key = tbl::MY_ID_AS_GIVEN_BY_YRS.name;
    let mut missing = Vec::new();
    for b in &page {
        let id = &b.my_id_as_given_by_yrs;
        if !existing_ids.contains(id) {
            missing.push(id.clone());
            continue;
        }
        set_on_page(&page_id, key, id, tbl::CONTENT.name, b.content.clone()).await?;
        set_on_page(&page_id, key, id, tbl::META.name, b.meta.clone()).await?;
        set_on_page(&page_id, key, id, tbl::FRAC_POSITION.name, b.frac_position.clone()).await?;
    }
    // Also fixes which row is the title.
    add_every_block_rows_from_received_letter(page, missing).await
}
