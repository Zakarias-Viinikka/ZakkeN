use protocol::error::DbError;
use protocol::new_table::{
    ColumnDef, ColumnDefBuilder, ColumnType, builder_to_column_def, not_null_col,
};
use protocol::payload::AddColumnIn;
use web_internal_db::db_helper;

use crate::tbl_every_block_in_existence;
use crate::tbl_pages;
use crate::web_migrations::helpers::ADbTable;
use crate::web_migrations::schemas::{version0, version2, version3, version4};

const PAGES_TABLE_NAME: &str = "pages";

pub fn entire_table() -> Vec<ADbTable> {
    vec![
        ADbTable {
            table_name: crate::tbl_client_love_letter::TABLE_NAME.to_string(),
            columns: version0::client_love_letter_columns(),
        },
        ADbTable {
            table_name: tbl_every_block_in_existence::TABLE_NAME.to_string(),
            columns: version4::every_block_in_existence_columns(),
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
            table_name: crate::tbl_seen_server_letters::TABLE_NAME.to_string(),
            columns: version0::seen_server_letters_columns(),
        },
    ]
}

pub fn pages_columns() -> Vec<ColumnDef> {
    let mut columns = version3::pages_columns();
    columns.push(not_null_col(
        ColumnType::Blob,
        tbl_pages::VEC_EMBED.name,
    ));
    columns
}

pub async fn create_fts_table() -> Result<(), DbError> {
    version2::create_fts_table().await
}

pub async fn update_from_old_version() -> Result<(), DbError> {
    db_helper::begin_all_or_nothing().await?;

    match add_vec_embed_column().await {
        Ok(()) => db_helper::everything_went_perfectly().await,
        Err(e) => {
            if let Err(rollback_error) = db_helper::regret_everything().await {
                return Err(DbError::BadCode(format!(
                    "web_migrations/schemas/version5.rs, update_from_old_version: adding the vec_embed column failed: {e}. Rolling back failed too: {rollback_error}"
                )));
            }
            Err(e)
        }
    }
}

/// SQLite refuses a NOT NULL added column without a default, so the column
/// comes in NOT NULL with an empty blob as default; existing rows get x''.
async fn add_vec_embed_column() -> Result<(), DbError> {
    let column = builder_to_column_def(ColumnDefBuilder(
        tbl_pages::VEC_EMBED.name.to_string(),
        ColumnType::Blob,
        false,
        true,
        false,
        "x''".to_string(),
        false,
    ));
    db_helper::add_column(AddColumnIn {
        table_name: tbl_pages::TABLE_NAME.to_string(),
        column,
    })
    .await
}