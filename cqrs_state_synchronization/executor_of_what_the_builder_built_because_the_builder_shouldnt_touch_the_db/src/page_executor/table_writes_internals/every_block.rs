use client_table_blueprints::tbl_every_block_in_existence::{
    self, new_every_block_in_existence_row,
};
use client_table_blueprints::tbl_pages;
use data_builder_for_operations_that_need_to_be_correct::{
    BlocksToInsertCtx, EveryBlockInExistenceInsertCtx, EveryBlockInExistenceUpdateCtx,
};
use error_stuff::CqrsErr;
use protocol::error::DbError;
use protocol::payload::{
    DeleteRowWhereIn, EditColInRowWhereIn, GetSingleColIn, InsertDataAndGetColIn, InsertDataIn,
    JoinType, SelectArgument, SelectArguments,
};
use protocol::row_col::Col;
use protocol::schema_helper::DestructDbReturnCol;
use web_internal_db::db_helper;

use super::set_column_where;

pub async fn insert_single_every_block_row(
    insert_ctx: EveryBlockInExistenceInsertCtx,
) -> Result<(), CqrsErr> {
    insert_block_row(
        false,
        insert_ctx.my_id_as_given_by_yrs,
        insert_ctx.content,
        insert_ctx.id_of_page_i_belong_to,
        insert_ctx.frac_position,
        insert_ctx.is_part_of_main_menu_page,
        insert_ctx.meta,
    )
    .await
}

pub async fn insert_into_every_block_in_existence(
    insert_ctx: BlocksToInsertCtx,
) -> Result<i64, CqrsErr> {
    let title = insert_ctx.title_block;
    let title_db_id = insert_block_row_and_get_db_id(
        true,
        title.my_id_as_given_by_yrs,
        title.content,
        title.id_of_page_i_belong_to,
        title.frac_position,
        title.is_part_of_main_menu_page,
        String::new(),
    )
    .await?;

    let normal = insert_ctx.normal_block;
    insert_block_row(
        false,
        normal.my_id_as_given_by_yrs,
        normal.content,
        normal.id_of_page_i_belong_to,
        normal.frac_position,
        normal.is_part_of_main_menu_page,
        String::new(),
    )
    .await?;

    Ok(title_db_id)
}

/// Both the block id and the page id, not just the block id.
///
/// A cross-page move reuses the block id: the pair of letters is "remove it from
/// page A, add it to page B, same id". If B's letter lands first, a delete keyed
/// on the block id alone matches the row on B as well and the block disappears
/// from the page it was just moved to.
pub async fn delete_every_block_row(block_id: String, page_id: String) -> Result<(), CqrsErr> {
    db_helper::delete_row_where(DeleteRowWhereIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.to_string(),
        arguments: SelectArguments::Two {
            first: SelectArgument::XEqualY {
                x: tbl_every_block_in_existence::MY_ID_AS_GIVEN_BY_YRS
                    .name
                    .to_string(),
                y: block_id,
            },
            join: JoinType::And,
            second: SelectArgument::XEqualY {
                x: tbl_every_block_in_existence::ID_OF_PAGE_I_BELONG_TO
                    .name
                    .to_string(),
                y: page_id,
            },
        },
    })
    .await?;
    Ok(())
}

pub async fn update_block_frac_position(
    block_id: String,
    new_frac_position: String,
) -> Result<(), CqrsErr> {
    set_column_where(
        tbl_every_block_in_existence::TABLE_NAME,
        tbl_every_block_in_existence::MY_ID_AS_GIVEN_BY_YRS.name,
        block_id,
        tbl_every_block_in_existence::FRAC_POSITION.name,
        Col::Text(new_frac_position),
    )
    .await
}

pub async fn update_every_block_content(
    update_ctx: EveryBlockInExistenceUpdateCtx,
) -> Result<(), CqrsErr> {
    set_column_where(
        tbl_every_block_in_existence::TABLE_NAME,
        tbl_every_block_in_existence::MY_ID_AS_GIVEN_BY_YRS.name,
        update_ctx.block_id,
        tbl_every_block_in_existence::CONTENT.name,
        Col::Text(update_ctx.new_content),
    )
    .await
}

pub async fn update_every_block_meta(
    block_id: String,
    new_meta: String,
) -> Result<(), CqrsErr> {
    set_column_where(
        tbl_every_block_in_existence::TABLE_NAME,
        tbl_every_block_in_existence::MY_ID_AS_GIVEN_BY_YRS.name,
        block_id,
        tbl_every_block_in_existence::META.name,
        Col::Text(new_meta),
    )
    .await
}

pub async fn mark_all_blocks_for_page_disabled(page_id: String) -> Result<(), CqrsErr> {
    set_column_where(
        tbl_every_block_in_existence::TABLE_NAME,
        tbl_every_block_in_existence::ID_OF_PAGE_I_BELONG_TO.name,
        page_id,
        tbl_every_block_in_existence::PAGE_IS_DISABLED.name,
        Col::Text("true".to_string()),
    )
    .await
}

pub async fn mark_all_blocks_for_page_enabled(page_id: String) -> Result<(), CqrsErr> {
    set_column_where(
        tbl_every_block_in_existence::TABLE_NAME,
        tbl_every_block_in_existence::ID_OF_PAGE_I_BELONG_TO.name,
        page_id,
        tbl_every_block_in_existence::PAGE_IS_DISABLED.name,
        Col::Text("false".to_string()),
    )
    .await
}

/// Only the title row. `get_all_menu_pages` and `get_all_disabled_pages` both
/// filter on `is_title = true`, so the other rows' copy is never read.
pub async fn mark_title_block_for_page_main_menu_status(
    page_id: String,
    is_main_menu_page: bool,
) -> Result<(), CqrsErr> {
    db_helper::edit_col_in_row_where(EditColInRowWhereIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.to_string(),
        where_clause: SelectArguments::Two {
            first: SelectArgument::XEqualY {
                x: tbl_every_block_in_existence::IS_TITLE.name.to_string(),
                y: "true".to_string(),
            },
            join: JoinType::And,
            second: SelectArgument::XEqualY {
                x: tbl_every_block_in_existence::ID_OF_PAGE_I_BELONG_TO
                    .name
                    .to_string(),
                y: page_id,
            },
        },
        column: tbl_every_block_in_existence::IS_PART_OF_MAIN_MENU_PAGE
            .name
            .to_string(),
        new_value: Col::Text(is_main_menu_page.to_string()),
    })
    .await?;
    Ok(())
}

pub async fn insert_block_row(
    is_title: bool,
    my_id_as_given_by_yrs: String,
    content: String,
    id_of_page_i_belong_to: String,
    frac_position: String,
    is_part_of_main_menu_page: bool,
    meta: String,
) -> Result<(), CqrsErr> {
    let page_is_disabled = page_disabled_in_pages_row(&id_of_page_i_belong_to).await?;
    let mut values = new_every_block_in_existence_row(
        is_title,
        is_part_of_main_menu_page,
        content,
        my_id_as_given_by_yrs,
        id_of_page_i_belong_to,
        frac_position,
        meta,
    )?;
    // `new_every_block_in_existence_row` writes "false" here because that is
    // right for a block on a live page, which is the common case. A block added
    // to an already-disabled page — a remote edit that lands after the disable
    // letter — used to come in enabled, so the page had live rows among disabled
    // ones and `get_page_is_disabled` (which reads one row of the page at
    // random) could answer either way.
    for value in values.iter_mut() {
        if value.column_name == tbl_every_block_in_existence::PAGE_IS_DISABLED.name {
            value.value = Col::Text(page_is_disabled.to_string());
        }
    }
    db_helper::insert_data(InsertDataIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        values,
    })
    .await?;
    Ok(())
}

/// Whether the page's own row says it is disabled.
///
/// The pages row is the record of the disable; the per-block column is a mirror
/// of it, and this is the read used to write that mirror. A page whose row is
/// missing reads as enabled, which is what an insert for an unknown page should
/// do rather than fail the whole letter.
async fn page_disabled_in_pages_row(page_id: &str) -> Result<bool, CqrsErr> {
    let out = db_helper::get_single_col(GetSingleColIn {
        table_name: tbl_pages::TABLE_NAME.into(),
        arguments: SelectArguments::Single(SelectArgument::XEqualY {
            x: tbl_pages::PAGE_ID.name.to_string(),
            y: page_id.to_string(),
        }),
        column_to_read: tbl_pages::PAGE_STATUS.name.to_string(),
    })
    .await?;
    let status = match tbl_pages::PAGE_STATUS.try_destruct_db_col(out.value) {
        Ok(Some(status)) => status,
        Ok(None) => return Ok(false),
        Err(e) => {
            return Err(CqrsErr::DbErrorContainer(DbError::IllegalInput(format!(
                "page_is_disabled for page {page_id} could not be read as text: {e}"
            ))));
        }
    };
    Ok(status == "true")
}

async fn insert_block_row_and_get_db_id(
    is_title: bool,
    my_id_as_given_by_yrs: String,
    content: String,
    id_of_page_i_belong_to: String,
    frac_position: String,
    is_part_of_main_menu_page: bool,
    meta: String,
) -> Result<i64, CqrsErr> {
    let values = new_every_block_in_existence_row(
        is_title,
        is_part_of_main_menu_page,
        content,
        my_id_as_given_by_yrs,
        id_of_page_i_belong_to,
        frac_position,
        meta,
    )?;
    let out = db_helper::insert_data_and_get_col(InsertDataAndGetColIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        values,
        column_to_return: "id".to_string(),
    })
    .await?;
    match out.value {
        Col::Integer(i) => Ok(i),
        _ => Err(CqrsErr::DbErrorContainer(DbError::ColDestructFail(
            "title block id was not an integer".into(),
        ))),
    }
}
