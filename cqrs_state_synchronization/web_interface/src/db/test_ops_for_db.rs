use std::sync::Arc;

use client_table_blueprints::tbl_every_block_in_existence;
use client_table_blueprints::tbl_pages;
use client_table_blueprints::web_migrations::main_for_wiping_the_db_and_starting_at_version_0::wipe_the_db_and_start_at_version_0;
use data_builder_for_operations_that_need_to_be_correct::create_page;
use error_stuff::CqrsErr;
use my_yrs_lib::YrsActivePages;
use protocol::payload::{ColumnValue, GetDataIn, InsertDataIn, SelectArgument, SelectArguments};
use protocol::row_col::Col;
use protocol::schema_helper::DestructDbReturnCol;
use web_internal_db::db_helper;

use crate::db::cached_ids::current_session_id;
use crate::db::write_lock::WRITE_LOCK;

pub async fn read_titles() -> Result<Vec<String>, CqrsErr> {
    let out = db_helper::get_data(GetDataIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.into(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec![
            tbl_every_block_in_existence::IS_TITLE.name.to_string(),
            tbl_every_block_in_existence::CONTENT.name.to_string(),
        ],
    })
    .await?;

    let mut titles = Vec::new();
    for row in out.rows {
        let mut cols = row.cols.into_iter();
        let is_title = tbl_every_block_in_existence::IS_TITLE
            .try_destruct_db_col(cols.next().ok_or_else(|| {
                CqrsErr::DbErrorContainer(protocol::error::DbError::BadCode(
                    "missing is_title col".to_string(),
                ))
            })?)
            .map_err(|e| CqrsErr::DbErrorContainer(protocol::error::DbError::BadCode(e)))?
            .unwrap_or_default();
        if is_title != "true" {
            continue;
        }
        let content = tbl_every_block_in_existence::CONTENT
            .try_destruct_db_col(cols.next().ok_or_else(|| {
                CqrsErr::DbErrorContainer(protocol::error::DbError::BadCode(
                    "missing content col".to_string(),
                ))
            })?)
            .map_err(|e| CqrsErr::DbErrorContainer(protocol::error::DbError::BadCode(e)))?
            .unwrap_or_default();
        titles.push(content);
    }
    Ok(titles)
}

pub async fn read_client_state() -> Result<String, CqrsErr> {
    let user_id = crate::db::key_value_storage_db_actions::read_key_value_from_db("user_id")
        .await?
        .unwrap_or_default();
    let server_name =
        crate::db::key_value_storage_db_actions::read_key_value_from_db("server_user_name")
            .await?
            .unwrap_or_default();
    let drift = crate::db::key_value_storage_db_actions::read_key_value_from_db("drift_version")
        .await?
        .unwrap_or_default();
    let port = crate::owner_of_interacting_with_server::server_port::get_port()
        .map(|p| p.to_string())
        .unwrap_or_default();
    let url = web_sys::window()
        .and_then(|w| w.location().href().ok())
        .unwrap_or_default();
    let pages = db_helper::get_data(GetDataIn {
        table_name: tbl_pages::TABLE_NAME.into(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec![
            tbl_pages::PAGE_ID.name.to_string(),
            tbl_pages::PAGE_STATUS.name.to_string(),
        ],
    })
    .await?;
    let page_count = pages.rows.len();
    let mut pages_json = Vec::with_capacity(page_count);
    for row in pages.rows {
        let mut cols = row.cols.into_iter();
        let page_id =
            tbl_pages::PAGE_ID
                .try_destruct_db_col(cols.next().ok_or_else(|| {
                    bad_pages_row("a pages row has no page_id column".to_string())
                })?)
                .map_err(|e| bad_pages_row(format!("page_id is not text: {e}")))?
                .ok_or_else(|| bad_pages_row("page_id was null".to_string()))?;
        let page_is_disabled = match cols.next() {
            Some(Col::Text(text)) => text,
            other => {
                return Err(bad_pages_row(format!(
                    "page_status of page {page_id} is not text: {other:?}"
                )));
            }
        };
        pages_json.push(leptos::serde_json::json!({
            "page_id": page_id,
            "page_is_disabled": page_is_disabled,
        }));
    }
    let state = leptos::serde_json::json!({
        "url": url,
        "user_id": user_id,
        "server_name": server_name,
        "drift_version": drift,
        "port": port,
        "page_count": page_count,
        "pages": pages_json,
    });
    Ok(state.to_string())
}

fn bad_pages_row(what: String) -> CqrsErr {
    CqrsErr::DbErrorContainer(protocol::error::DbError::BadCode(format!(
        "db/test_ops_for_db.rs, read_client_state: {what}"
    )))
}

/// Drops every local table, rebuilds the version0 schema and seeds it with
/// three pages in the old shape: two whose `page_status` blob is empty, and
/// one whose blob marks it deleted. The reload that follows is what runs the
/// migration chain, so this only ever leaves the db sitting on version0.
pub async fn reset_to_version_0() -> Result<(), CqrsErr> {
    let _guard = WRITE_LOCK.acquire().await;
    let seed_rows = build_version_0_seed_rows(current_session_id())?;

    wipe_the_db_and_start_at_version_0().await?;

    for values in seed_rows {
        db_helper::insert_data(InsertDataIn {
            table_name: tbl_pages::TABLE_NAME.to_string(),
            values,
        })
        .await?;
    }
    Ok(())
}

/// These are the version0 column names, written out because they no longer
/// exist as constants: version3 renames page_status to page_is_disabled and
/// turns it into text. A drifted version0 is supposed to break this loudly.
const VERSION_0_PAGE_ID: &str = "page_id";
const VERSION_0_BLOBBED_PAGE: &str = "blobbed_page";
const VERSION_0_PAGE_STATUS: &str = "page_status";
const VERSION_0_VERSION: &str = "version";
const VERSION_0_IS_MAIN_MENU_PAGE: &str = "is_main_menu_page";

fn build_version_0_seed_rows(session_id: String) -> Result<Vec<Vec<ColumnValue>>, CqrsErr> {
    // two visible pages and one disabled one, so the migration gets an empty
    // blob, another empty blob, and a blob that says a page was deleted
    let is_disabled_per_page = [false, false, true];

    let mut rows = Vec::with_capacity(is_disabled_per_page.len());
    for is_disabled in is_disabled_per_page {
        let page = create_page(true, session_id.clone())?.page_to_insert;
        let page_status_blob = version_0_page_status_blob(&page.page_id, is_disabled)?;

        rows.push(vec![
            ColumnValue {
                column_name: VERSION_0_PAGE_ID.to_string(),
                value: Col::Text(page.page_id),
            },
            ColumnValue {
                column_name: VERSION_0_BLOBBED_PAGE.to_string(),
                value: Col::Blob(page.blobbed_page),
            },
            ColumnValue {
                column_name: VERSION_0_PAGE_STATUS.to_string(),
                value: Col::Blob(page_status_blob),
            },
            ColumnValue {
                column_name: VERSION_0_VERSION.to_string(),
                value: Col::Blob(page.version),
            },
            ColumnValue {
                column_name: VERSION_0_IS_MAIN_MENU_PAGE.to_string(),
                value: Col::Text(page.is_main_menu_page.to_string()),
            },
        ]);
    }
    Ok(rows)
}

/// An empty blob is what `new_page_row` used to write for a page that is
/// active, and `is_page_active` treats a missing entry as active anyway.
/// A disabled page needs the blob to actually carry the false.
fn version_0_page_status_blob(page_id: &str, is_disabled: bool) -> Result<Vec<u8>, CqrsErr> {
    if !is_disabled {
        return Ok(Vec::new());
    }
    let active_pages = Arc::new(YrsActivePages::new_empty());
    active_pages
        .clone()
        .mark_page_deleted(page_id.to_string())?;
    Ok(active_pages.snapshot()?)
}
