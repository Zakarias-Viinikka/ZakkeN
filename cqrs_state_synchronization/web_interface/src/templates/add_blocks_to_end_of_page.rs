use error_stuff::CqrsErr;
use my_yrs_lib::yrs_wrapper::PositionToInsert;

use crate::db::cached_ids::{current_session_id, current_user_id};
use crate::db::reads_wrapper::blocks::get_existing_blocks_for_page;
use crate::db::reads_wrapper::pages::get_yrs_unblobbed;
use crate::db::ui_ops::add_block;
use crate::get_time;

/// Adds (content, meta) rows to the bottom of the page, in order.
pub async fn add_blocks_to_end_of_page(
    page_id: String,
    rows: Vec<(String, String)>,
) -> Result<(), CqrsErr> {
    let mut above = get_existing_blocks_for_page(page_id.clone())
        .await?
        .pop()
        .map(|b| b.block_id);
    let yrs = get_yrs_unblobbed(page_id, current_user_id(), get_time()).await?;

    for (content, meta) in rows {
        let position = PositionToInsert::Between {
            block_id_of_above: above,
            block_id_of_below: None,
        };
        let new_id = add_block(
            yrs.clone(),
            content,
            meta,
            position,
            false,
            current_session_id(),
        )
        .await?;
        above = Some(new_id);
    }
    Ok(())
}
