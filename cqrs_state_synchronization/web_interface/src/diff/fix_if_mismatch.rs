use std::sync::Arc;

use client_table_blueprints::tbl_every_block_in_existence::{
    self, new_every_block_in_existence_row,
};
use error_stuff::CqrsErr;
use my_yrs_lib::BossOfYrs;
use protocol::payload::{DeleteRowWhereIn, InsertDataIn, SelectArgument, SelectArguments};
use protocol::row_col::Col;
use web_internal_db::db_helper;

use crate::db::reads_wrapper::pages::get_page_disabled_from_pages_row;
use crate::diff::check_diff::{BlockFromYrsDoc, check_diff};

/// Fixes the mirror if it disagrees with the page's yrs doc: deletes the
/// page's rows in `every_block_in_existence` and reinserts them from the doc.
/// Returns the doc's blocks either way.
pub async fn fix_if_mismatch(
    page_id: String,
    is_main_menu_page: bool,
    boss: &Arc<BossOfYrs>,
) -> Result<Vec<BlockFromYrsDoc>, CqrsErr> {
    let outcome = check_diff(page_id.clone(), boss).await?;
    if outcome.differs {
        rebuild_every_block_from_yrs(page_id, is_main_menu_page, &outcome.blocks).await?;
    }
    Ok(outcome.blocks)
}

async fn rebuild_every_block_from_yrs(
    page_id: String,
    is_main_menu_page: bool,
    blocks: &[BlockFromYrsDoc],
) -> Result<(), CqrsErr> {
    let page_is_disabled = get_page_disabled_from_pages_row(page_id.clone()).await?;

    db_helper::delete_row_where(DeleteRowWhereIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.to_string(),
        arguments: SelectArguments::Single(SelectArgument::XEqualY {
            x: tbl_every_block_in_existence::ID_OF_PAGE_I_BELONG_TO
                .name
                .to_string(),
            y: page_id.clone(),
        }),
    })
    .await?;

    for b in blocks {
        let mut values = new_every_block_in_existence_row(
            b.is_title,
            is_main_menu_page,
            b.content.clone(),
            b.block_id.clone(),
            page_id.clone(),
            b.frac_position.clone(),
            b.meta.clone(),
        )?;
        // `new_every_block_in_existence_row` writes "false" for this column, so
        // the page's real disabled state has to be put back in.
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
    }
    Ok(())
}
