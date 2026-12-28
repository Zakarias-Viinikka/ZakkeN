use error_stuff::CqrsErr;

use super::{SHARED_TEMPLATE_TITLE_PREFIX, add_blocks_to_end_of_page};
use crate::db::ui_ops::create_new_page;

/// Saves a template and returns its page id. The first block holds the
/// title pattern, and each body line becomes one block after it.
pub async fn main_for_saving_a_new_template(
    name: String,
    title_pattern: String,
    body: String,
) -> Result<String, CqrsErr> {
    let title = format!("{SHARED_TEMPLATE_TITLE_PREFIX}{name}");
    // without this the first body line would be read as the title pattern
    let title_pattern = if title_pattern.trim().is_empty() {
        "{{date}} {{time}}".to_string()
    } else {
        title_pattern
    };
    let page_id = create_new_page(title, false).await?;
    let rows = std::iter::once(title_pattern.as_str())
        .chain(body.lines())
        .map(|line| (line.to_string(), String::new()))
        .collect();
    add_blocks_to_end_of_page(page_id.clone(), rows).await?;
    Ok(page_id)
}
