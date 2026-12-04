//need page to compare. (not necessarily live one)

use crate::db::reads_wrapper::blocks as reads_blocks;
use crate::leptos_components::small_components::popup::show_error;
use crate::live_verification::compare_sqlite_with_yrs::helpers::*;
use crate::page_state::OpenPages;
use error_stuff::CqrsErr;

/// Fire-and-forget entry point for the UI.
pub fn verify_page_and_report(page_id: String, openp: OpenPages) {
    leptos::task::spawn_local(async move {
        match sqlite_matches_yrs(page_id.clone(), &openp).await {
            Ok(true) => {}
            Ok(false) => show_error(format!("sqlite and yrs don't match for page {page_id}")),
            Err(e) => show_error(format!(
                "live verification couldn't run for page {page_id}: {e:?}"
            )),
        }
    });
}

/// Ok(true) if sqlite and yrs hold the same blocks in the same order with
/// the same content. Err only if one side couldn't be read.
pub async fn sqlite_matches_yrs(page_id: String, openp: &OpenPages) -> Result<bool, CqrsErr> {
    ensure_a_page_is_open(&page_id)?;
    flush_pending_writes().await?;
    let yrs = get_yrs(&page_id, openp).await?;
    let sql_blocks = reads_blocks::get_all_blocks_for_page(page_id).await?;
    let yrs_blocks = yrs.get_entire_page().map_err(CqrsErr::YrsErrorContainer)?;
    Ok(blocks_match(&sql_blocks, &yrs_blocks))
}

mod helpers {

    use std::sync::Arc;

    use my_yrs_lib::{Block, BossOfYrs};

    use super::*;
    use crate::complex_state::{BlockRow, batcher_handle};
    use crate::db::cached_ids::current_user_id;
    use crate::db::reads_wrapper::pages as reads_pages;
    use crate::db::yrs_errors::yrs_error_at;

    const FILE: &str = "live_verification/compare_sqlite_with_yrs.rs";

    /// An unopened page slot has an empty page id (see `Page::new(String::new())`
    /// in main.rs). There is nothing to verify, and reading it would panic.
    pub fn ensure_a_page_is_open(page_id: &str) -> Result<(), CqrsErr> {
        if page_id.is_empty() {
            return Err(yrs_error_at(
                "no page is open: the page id is the default empty value".to_string(),
                "ensure_a_page_is_open",
                FILE,
            ));
        }
        Ok(())
    }

    /// Unflushed writes would show up as false mismatches.
    pub async fn flush_pending_writes() -> Result<(), CqrsErr> {
        batcher_handle::flush_now().await.map_err(|e| {
            yrs_error_at(
                format!("flush before verification failed: {e:?}"),
                "flush_pending_writes",
                FILE,
            )
        })
    }

    pub async fn get_yrs(page_id: &str, openp: &OpenPages) -> Result<Arc<BossOfYrs>, CqrsErr> {
        if let Some(boss) = openp.boss_for_page(page_id) {
            return Ok(boss);
        }
        get_yrs_from_page_id(page_id).await
    }

    async fn get_yrs_from_page_id(page_id: &str) -> Result<Arc<BossOfYrs>, CqrsErr> {
        Ok(
            reads_pages::get_yrs_unblobbed(
                page_id.to_string(),
                current_user_id(),
                crate::get_time(),
            )
            .await?,
        )
    }

    /// Both slices are already in frac order, so block i on one side must
    /// be block i on the other.
    pub fn blocks_match(sql: &[BlockRow], yrs: &[Block]) -> bool {
        if sql.len() != yrs.len() {
            return false;
        }
        sql.iter().zip(yrs).all(|(s, y)| block_is_same(s, y))
    }

    fn block_is_same(s: &BlockRow, y: &Block) -> bool {
        s.block_id == y.id_in_yrs && s.content == y.text
    }
}