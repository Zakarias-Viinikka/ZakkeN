use protocol::new_table::{ColumnDef, ColumnType, default_col, id_column, not_null_col, not_null_unique_col};

use crate::db::schema::migration::helpers::ADbTable;

/// The shape the server's database had before schema_version existed.
/// This is what an old database looks like on disk, captured so the
/// migration chain has a real starting point.
pub fn entire_table() -> Vec<ADbTable> {
    vec![
        ADbTable {
            table_name: "drift_version".to_string(),
            columns: drift_version_columns(),
        },
        ADbTable {
            table_name: "key_value_storage".to_string(),
            columns: key_value_storage_columns(),
        },
        ADbTable {
            table_name: "logs".to_string(),
            columns: logs_columns(),
        },
        ADbTable {
            table_name: "love_letters_from_clients".to_string(),
            columns: love_letters_from_clients_columns(),
        },
        ADbTable {
            table_name: "pages".to_string(),
            columns: pages_columns(),
        },
        ADbTable {
            table_name: "registered_users".to_string(),
            columns: registered_users_columns(),
        },
        ADbTable {
            table_name: "unsent_love_letters".to_string(),
            columns: unsent_love_letters_columns(),
        },
    ]
}

pub fn drift_version_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_col(ColumnType::Text, "version"),
        not_null_col(ColumnType::Text, "reason"),
        default_col(ColumnType::Text, "drift_solution"),
    ]
}

pub fn key_value_storage_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_unique_col(ColumnType::Text, "key"),
        not_null_col(ColumnType::Text, "value"),
    ]
}

pub fn logs_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_col(ColumnType::Integer, "timestamp"),
        not_null_col(ColumnType::Text, "level"),
        not_null_col(ColumnType::Text, "category"),
        not_null_col(ColumnType::Text, "source"),
        not_null_col(ColumnType::Text, "session_id"),
        not_null_col(ColumnType::Text, "message"),
    ]
}

pub fn love_letters_from_clients_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_col(ColumnType::Blob, "love_letter"),
        not_null_col(ColumnType::Text, "target_page"),
    ]
}

pub fn pages_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_unique_col(ColumnType::Text, "page_id"),
        not_null_col(ColumnType::Blob, "blobbed_page"),
        not_null_col(ColumnType::Blob, "page_status"),
        not_null_col(ColumnType::Blob, "version"),
        not_null_col(ColumnType::Text, "is_main_menu_page"),
    ]
}

pub fn registered_users_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_unique_col(ColumnType::Text, "user_name"),
    ]
}

pub fn unsent_love_letters_columns() -> Vec<ColumnDef> {
    vec![
        id_column(),
        not_null_col(ColumnType::Text, "user_name"),
        not_null_col(ColumnType::Integer, "letter_id"),
    ]
}
