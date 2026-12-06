use client_table_blueprints::tbl_logs;
use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;
use protocol::payload::InsertDataIn;

pub fn insert_log(
    liver: &LiveForever,
    timestamp: i64,
    level: &str,
    category: &str,
    source: &str,
    session_id: &str,
    message: &str,
) -> Result<(), DbError> {
    let row = tbl_logs::new_log_row(
        timestamp,
        level.to_string(),
        category.to_string(),
        source.to_string(),
        session_id.to_string(),
        message.to_string(),
    )
    .map_err(|e| DbError::BadCode(format!("couldn't build log row: {e:?}")))?;

    liver.insert_data(InsertDataIn {
        table_name: tbl_logs::TABLE_NAME.to_string(),
        values: row,
    })
}
