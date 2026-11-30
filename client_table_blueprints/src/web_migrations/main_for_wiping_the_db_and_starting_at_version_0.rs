use protocol::error::DbError;
use protocol::payload::DropTableIn;
use web_internal_db::db_helper;

use crate::web_migrations::db_actions_for_schema_version_table::{
    ensure_schema_version_table_exists, write_schema_version,
};
use crate::web_migrations::helpers::create_table_from_scratch;
use crate::web_migrations::schema_versions::SchemaVersion;
use crate::web_migrations::schemas::version0;

/// Drops every table, rebuilds the version0 schema and stores version 0.
/// Nothing here runs the migration chain: the next call to
/// `bring_the_db_to_the_newest_schema_version` does that, on a db that
/// looks exactly like one that has been sitting on version0.
pub async fn wipe_the_db_and_start_at_version_0() -> Result<(), DbError> {
    drop_every_table().await?;
    create_table_from_scratch(version0::entire_table()).await?;
    ensure_schema_version_table_exists().await?;
    write_schema_version(SchemaVersion::Version0.to_int()).await
}

async fn drop_every_table() -> Result<(), DbError> {
    let table_names = db_helper::list_tables().await?.table_names;
    for table_name in table_names {
        db_helper::force_drop_table(DropTableIn { table_name }).await?;
    }
    Ok(())
}
