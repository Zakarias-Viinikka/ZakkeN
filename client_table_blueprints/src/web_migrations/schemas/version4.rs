use protocol::error::DbError;
use protocol::new_table::{
    ColumnDef, ColumnDefBuilder, ColumnType, builder_to_column_def, id_column, not_null_col,
};
use protocol::payload::AddColumnIn;
use web_internal_db::db_helper;

use crate::tbl_every_block_in_existence;
use crate::web_migrations::helpers::ADbTable;
use crate::web_migrations::schemas::{version0, version2, version3};

const PAGES_TABLE_NAME: &str = "pages";

pub fn entire_table() -> Vec<ADbTable> {
    vec![
        ADbTable {
            table_name: "client_love_letter".to_string(),
            columns: version0::client_love_letter_columns(),
        },
        ADbTable {
            table_name: tbl_every_block_in_existence::TABLE_NAME.to_string(),
            columns: every_block_in_existence_columns(),
        },
        ADbTable {
            table_name: "key_value_storage".to_string(),
            columns: version0::key_value_storage_columns(),
        },
        ADbTable {
            table_name: PAGES_TABLE_NAME.to_string(),
            columns: version3::pages_columns(),
        },
        ADbTable {
            table_name: "seen_server_letters".to_string(),
            columns: version0::seen_server_letters_columns(),
        },
    ]
}

pub fn every_block_in_existence_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_col(ColumnType::Text, "is_title"),
        not_null_col(ColumnType::Text, "is_part_of_main_menu_page"),
        not_null_col(ColumnType::Text, "content"),
        not_null_col(ColumnType::Text, "my_id_as_given_by_yrs"),
        not_null_col(ColumnType::Text, "id_of_page_i_belong_to"),
        not_null_col(ColumnType::Text, "frac_position"),
        not_null_col(ColumnType::Text, "page_is_disabled"),
        not_null_col(ColumnType::Text, tbl_every_block_in_existence::META.name),
    ]
}

pub async fn create_fts_table() -> Result<(), DbError> {
    version2::create_fts_table().await
}

pub async fn update_from_old_version() -> Result<(), DbError> {
    db_helper::begin_all_or_nothing().await?;

    match add_meta_column().await {
        Ok(()) => db_helper::everything_went_perfectly().await,
        Err(e) => {
            if let Err(rollback_error) = db_helper::regret_everything().await {
                return Err(DbError::BadCode(format!(
                    "web_migrations/schemas/version4.rs, update_from_old_version: adding the meta column failed: {e}. Rolling back failed too: {rollback_error}"
                )));
            }
            Err(e)
        }
    }
}

/// SQLite refuses a NOT NULL added column without a default, so the column
/// comes in NOT NULL with an empty-string default; existing rows get "".
async fn add_meta_column() -> Result<(), DbError> {
    let column = builder_to_column_def(ColumnDefBuilder(
        tbl_every_block_in_existence::META.name.to_string(),
        ColumnType::Text,
        false,
        true,
        false,
        "''".to_string(),
        false,
    ));
    db_helper::add_column(AddColumnIn {
        table_name: tbl_every_block_in_existence::TABLE_NAME.to_string(),
        column,
    })
    .await
}
