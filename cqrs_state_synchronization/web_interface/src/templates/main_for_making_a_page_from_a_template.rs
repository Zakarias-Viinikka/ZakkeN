use error_stuff::CqrsErr;

use super::{add_blocks_to_end_of_page, fill_in_date_and_time_placeholders};
use crate::db::reads_wrapper::blocks::get_existing_blocks_for_page;
use crate::db::ui_ops::create_new_page;

/// Makes a page from the template, kept out of the main menu, and returns
/// its page id.
pub async fn main_for_making_a_page_from_a_template(
    template_page_id: String,
) -> Result<String, CqrsErr> {
    let mut rows = get_existing_blocks_for_page(template_page_id)
        .await?
        .into_iter()
        .filter(|b| !b.is_title)
        // skips any empty starting block above the title pattern
        .skip_while(|b| b.content.trim().is_empty());

    let pattern = rows
        .next()
        .map(|b| b.content)
        .unwrap_or_else(|| "{{date}} {{time}}".to_string());
    let body = rows
        .map(|b| (fill_in_date_and_time_placeholders(&b.content), b.meta))
        .collect();

    let title = fill_in_date_and_time_placeholders(&pattern);
    let page_id = create_new_page(title, false).await?;
    add_blocks_to_end_of_page(page_id.clone(), body).await?;
    Ok(page_id)
}
