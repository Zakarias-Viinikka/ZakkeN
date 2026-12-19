use crate::db::operations_pages;
use db_wrapper::android_mascot::LiveForever;
use my_yrs_lib::BossOfYrs;
use my_yrs_lib::yrs_wrapper::{PositionToInsert, create_bookmark};
use protocol::error::DbError;
use std::sync::Arc;

/// Hard-copied from the web client's `dev_actions::insert_three_pages`.
/// Not a logical derivation: the e2e tests expect exactly these titles
/// and bodies, and this is where the server gets them without a client.
pub const SEED_PAGES: [(&str, &[&str]); 3] = [
    (
        "Grocery list",
        &["Milk", "Eggs", "Bread", "Butter", "Coffee beans"],
    ),
    (
        "Work notes",
        &[
            "Finish the report by Friday",
            "Call the client back",
            "Review PR #42",
        ],
    ),
    (
        "Ideas",
        &[
            "A notes app that syncs offline",
            "A drag-reorder UI without dependencies",
        ],
    ),
];

/// Insert the three dev seed pages into an empty pages table. Each page
/// is a fresh yrs doc: the title is the first block, each body line is
/// one block after it. Mirrors what the client ends up with after
/// create_page plus edit_title_for_page plus add_block.
pub fn seed_three_pages(liver: &LiveForever) -> Result<(), DbError> {
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_micros())
        .unwrap_or_default();
    let time = format!("{now}");

    for (title, body) in SEED_PAGES {
        let boss = Arc::new(BossOfYrs::new("server".to_string(), time.clone()));
        let page_id = boss.clone().page_id();

        boss.clone()
            .insert_new_block(
                title.to_string(),
                String::new(),
                PositionToInsert::AtEnd,
            )
            .map_err(|e| DbError::BadCode(format!("seed page {page_id}: title block: {e}")))?;

        for line in body {
            boss.clone()
                .insert_new_block(
                    line.to_string(),
                    String::new(),
                    PositionToInsert::AtEnd,
                )
                .map_err(|e| {
                    DbError::BadCode(format!("seed page {page_id}: body block: {e}"))
                })?;
        }

        let blobbed_page = boss
            .clone()
            .snapshot()
            .map_err(|e| DbError::BadCode(format!("seed page {page_id}: snapshot: {e}")))?;
        let version = create_bookmark(boss.clone())
            .map_err(|e| DbError::BadCode(format!("seed page {page_id}: bookmark: {e}")))?;

        operations_pages::insert_page(
            liver,
            &page_id,
            blobbed_page,
            "false".to_string(),
            version,
            "true",
        )?;
    }
    Ok(())
}
