use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;
use protocol::new_table::ColumnDef;
use protocol::payload::CreateTableIn;

#[derive(Clone)]
pub struct ADbTable {
    pub table_name: String,
    pub columns: Vec<ColumnDef>,
}

pub fn create_table_from_scratch(
    db_tables: Vec<ADbTable>,
    liver: &LiveForever,
) -> Result<(), DbError> {
    for db_table in db_tables {
        liver.create_table(CreateTableIn {
            table_name: db_table.table_name,
            columns: db_table.columns,
        })?;
    }
    Ok(())
}
