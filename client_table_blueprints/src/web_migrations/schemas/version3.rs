use std::sync::Arc;

use my_yrs_lib::YrsActivePages;
use protocol::error::DbError;
use protocol::new_table::{ColumnDef, ColumnType, id_column, not_null_col, not_null_unique_col};
use protocol::payload::{
    ColumnSource, EditColInRowWhereIn, FundamentallyEditExistingColIn, GetDataIn, SelectArgument,
    SelectArguments,
};
use protocol::row_col::Col;
use web_internal_db::db_helper;

use crate::web_migrations::helpers::ADbTable;
use crate::web_migrations::schemas::{version0, version2};

const PAGES_TABLE_NAME: &str = "pages";
const PAGE_ID_COLUMN_NAME: &str = "page_id";
const OLD_PAGE_STATUS_COLUMN_NAME: &str = "page_status";
const NEW_PAGE_STATUS_COLUMN_NAME: &str = "page_is_disabled";

pub fn entire_table() -> Vec<ADbTable> {
    vec![
        ADbTable {
            table_name: "client_love_letter".to_string(),
            columns: version0::client_love_letter_columns(),
        },
        ADbTable {
            table_name: "every_block_in_existence".to_string(),
            columns: version0::every_block_in_existence_columns(),
        },
        ADbTable {
            table_name: "key_value_storage".to_string(),
            columns: version0::key_value_storage_columns(),
        },
        ADbTable {
            table_name: PAGES_TABLE_NAME.to_string(),
            columns: pages_columns(),
        },
        ADbTable {
            table_name: "seen_server_letters".to_string(),
            columns: version0::seen_server_letters_columns(),
        },
    ]
}

pub fn pages_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_unique_col(ColumnType::Text, PAGE_ID_COLUMN_NAME),
        not_null_col(ColumnType::Blob, "blobbed_page"),
        not_null_col(ColumnType::Text, NEW_PAGE_STATUS_COLUMN_NAME),
        not_null_col(ColumnType::Blob, "version"),
        not_null_col(ColumnType::Text, "is_main_menu_page"),
    ]
}

pub async fn create_fts_table() -> Result<(), DbError> {
    version2::create_fts_table().await
}

pub async fn update_from_old_version() -> Result<(), DbError> {
    db_helper::begin_all_or_nothing().await?;

    match move_page_status_from_yrs_blob_to_text().await {
        Ok(()) => db_helper::everything_went_perfectly().await,
        Err(e) => {
            if let Err(rollback_error) = db_helper::regret_everything().await {
                return Err(DbError::BadCode(format!(
                    "web_migrations/schemas/version3.rs, update_from_old_version: converting page_status failed: {e}. Rolling back failed too: {rollback_error}"
                )));
            }
            Err(e)
        }
    }
}

async fn move_page_status_from_yrs_blob_to_text() -> Result<(), DbError> {
    let disabled_by_page_id = disabled_by_page_id().await?;
    write_page_is_disabled_values(&disabled_by_page_id).await?;
    rename_page_status_to_page_is_disabled().await
}

/// Reads every page's old `page_status` blob and asks its own yrs doc whether
/// that page is active. Everything is worked out before anything is written, so
/// a blob that fails to decode fails the migration with the table untouched.
async fn disabled_by_page_id() -> Result<Vec<(String, bool)>, DbError> {
    let out = db_helper::get_data(GetDataIn {
        table_name: PAGES_TABLE_NAME.to_string(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec![
            PAGE_ID_COLUMN_NAME.to_string(),
            OLD_PAGE_STATUS_COLUMN_NAME.to_string(),
        ],
    })
    .await?;

    let mut disabled_by_page_id = Vec::with_capacity(out.rows.len());

    for row in out.rows {
        let mut cols = row.cols.into_iter();
        let page_id_col = cols
            .next()
            .ok_or_else(|| missing_pages_col(PAGE_ID_COLUMN_NAME, "disabled_by_page_id"))?;
        let page_status_col = cols
            .next()
            .ok_or_else(|| missing_pages_col(OLD_PAGE_STATUS_COLUMN_NAME, "disabled_by_page_id"))?;

        let page_id = match page_id_col {
            Col::Text(page_id) => page_id,
            other => {
                return Err(DbError::BadCode(format!(
                    "web_migrations/schemas/version3.rs, disabled_by_page_id: page_id is not text: {other:?}"
                )));
            }
        };

        let page_status_blob = match page_status_col {
            Col::Blob(blob) => blob,
            other => {
                return Err(DbError::BadCode(format!(
                    "web_migrations/schemas/version3.rs, disabled_by_page_id: page_status of page {page_id} is not a blob: {other:?}"
                )));
            }
        };

        let is_disabled = is_page_disabled(&page_status_blob, &page_id)?;
        disabled_by_page_id.push((page_id, is_disabled));
    }

    Ok(disabled_by_page_id)
}

fn is_page_disabled(page_status_blob: &[u8], page_id: &str) -> Result<bool, DbError> {
    if page_status_blob.is_empty() {
        return Ok(false);
    }

    let active_pages = Arc::new(YrsActivePages::new(page_status_blob.to_vec()).map_err(|e| {
        DbError::BadCode(format!(
            "web_migrations/schemas/version3.rs, is_page_disabled: failed to decode the page_status blob of page {page_id}: {e}"
        ))
    })?);

    let is_active = active_pages.is_page_active(page_id.to_string()).map_err(|e| {
        DbError::BadCode(format!(
            "web_migrations/schemas/version3.rs, is_page_disabled: failed to read whether page {page_id} is active: {e}"
        ))
    })?;

    Ok(!is_active)
}

/// The column is still declared Blob here, which sqlite does not enforce, so the
/// text goes in as-is and the rename below carries it over to the text column.
async fn write_page_is_disabled_values(
    disabled_by_page_id: &[(String, bool)],
) -> Result<(), DbError> {
    for (page_id, is_disabled) in disabled_by_page_id {
        db_helper::edit_col_in_row_where(EditColInRowWhereIn {
            table_name: PAGES_TABLE_NAME.to_string(),
            where_clause: SelectArguments::Single(SelectArgument::XEqualY {
                x: PAGE_ID_COLUMN_NAME.to_string(),
                y: page_id.clone(),
            }),
            column: OLD_PAGE_STATUS_COLUMN_NAME.to_string(),
            new_value: Col::Text(is_disabled.to_string()),
        })
        .await?;
    }
    Ok(())
}

async fn rename_page_status_to_page_is_disabled() -> Result<(), DbError> {
    db_helper::fundamentally_edit_existing_col(FundamentallyEditExistingColIn {
        table_name: PAGES_TABLE_NAME.to_string(),
        column_name: OLD_PAGE_STATUS_COLUMN_NAME.to_string(),
        new_column: not_null_col(ColumnType::Text, NEW_PAGE_STATUS_COLUMN_NAME),
        source: ColumnSource::SameName,
    })
    .await
}

fn missing_pages_col(column_name: &str, method: &str) -> DbError {
    DbError::BadCode(format!(
        "web_migrations/schemas/version3.rs, {method}: a pages row is missing the {column_name} column"
    ))
}
