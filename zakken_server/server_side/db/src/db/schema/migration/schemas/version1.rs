use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;
use protocol::new_table::{ColumnDef, ColumnType, id_column, not_null_col, not_null_unique_col};
use protocol::payload::{
    ColumnSource, EditColInRowWhereIn, FundamentallyEditExistingColIn, GetDataIn, SelectArgument,
    SelectArguments,
};
use protocol::row_col::Col;

use crate::db::schema::migration::helpers::ADbTable;
use crate::db::schema::migration::schemas::version0;

const PAGES_TABLE_NAME: &str = "pages";
const OLD_PAGE_STATUS_COLUMN_NAME: &str = "page_status";
const NEW_PAGE_STATUS_COLUMN_NAME: &str = "page_is_disabled";

pub fn entire_table() -> Vec<ADbTable> {
    let mut tables = version0::entire_table();
    for table in tables.iter_mut() {
        if table.table_name == PAGES_TABLE_NAME {
            table.columns = pages_columns();
        }
    }
    tables
}

pub fn pages_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_unique_col(ColumnType::Text, "page_id"),
        not_null_col(ColumnType::Blob, "blobbed_page"),
        not_null_col(ColumnType::Text, NEW_PAGE_STATUS_COLUMN_NAME),
        not_null_col(ColumnType::Blob, "version"),
        not_null_col(ColumnType::Text, "is_main_menu_page"),
    ]
}

/// The disabled flag used to be a yrs document blob that the client
/// shipped; it is now a plain text column both sides read. Every
/// existing page is written as not disabled rather than decoding the
/// old blob, so pages that were disabled before this migration come
/// back enabled.
pub fn update_from_old_version(liver: &LiveForever) -> Result<(), DbError> {
    write_page_is_disabled_values(liver)?;
    rename_page_status_to_page_is_disabled(liver)
}

fn write_page_is_disabled_values(liver: &LiveForever) -> Result<(), DbError> {
    let out = liver.get_data(GetDataIn {
        table_name: PAGES_TABLE_NAME.to_string(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec![
            "page_id".to_string(),
            OLD_PAGE_STATUS_COLUMN_NAME.to_string(),
        ],
    })?;

    for row in out.rows {
        let mut cols = row.cols.into_iter();
        let page_id_col = cols.next().ok_or_else(|| {
            missing_pages_col("page_id", "write_page_is_disabled_values")
        })?;
        let page_id = match page_id_col {
            Col::Text(page_id) => page_id,
            other => {
                return Err(DbError::BadCode(format!(
                    "migration/schemas/version1.rs, write_page_is_disabled_values: page_id is not text: {other:?}"
                )));
            }
        };

        liver.edit_col_in_row_where(EditColInRowWhereIn {
            table_name: PAGES_TABLE_NAME.to_string(),
            where_clause: SelectArguments::Single(SelectArgument::XEqualY {
                x: "page_id".to_string(),
                y: page_id,
            }),
            column: OLD_PAGE_STATUS_COLUMN_NAME.to_string(),
            new_value: Col::Text("false".to_string()),
        })?;
    }

    Ok(())
}

fn rename_page_status_to_page_is_disabled(liver: &LiveForever) -> Result<(), DbError> {
    liver.fundamentally_edit_existing_col(FundamentallyEditExistingColIn {
        table_name: PAGES_TABLE_NAME.to_string(),
        column_name: OLD_PAGE_STATUS_COLUMN_NAME.to_string(),
        new_column: not_null_col(ColumnType::Text, NEW_PAGE_STATUS_COLUMN_NAME),
        source: ColumnSource::SameName,
    })
}

fn missing_pages_col(column_name: &str, method: &str) -> DbError {
    DbError::BadCode(format!(
        "migration/schemas/version1.rs, {method}: a pages row is missing the {column_name} column"
    ))
}
