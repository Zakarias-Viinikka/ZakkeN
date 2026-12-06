use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;

use crate::db::schema::migration::db_actions_for_schema_version_table::{
    ensure_schema_version_table_exists, read_stored_schema_version, write_schema_version,
};
use crate::db::schema::migration::helpers::create_table_from_scratch;
use crate::db::schema::migration::schema_versions::{CURRENT_VERSION, SchemaVersion};
use crate::db::schema::migration::schemas::current;
use crate::db::schema::migration::update_from_old_schema::update_until_newest_version;

/// Bring the server's database to CURRENT_VERSION. A database with no
/// pages table is fresh and gets built from `current` directly; an
/// existing one is migrated from whatever version it says it is on, and
/// version 0 means it predates the schema_version table.
pub fn bring_the_db_to_the_newest_schema_version(liver: &LiveForever) -> Result<(), DbError> {
    ensure_schema_version_table_exists(liver)?;

    let table_names = liver.list_tables()?.table_names;
    let db_is_fresh = !table_names.iter().any(|name| name.as_str() == "pages");

    if db_is_fresh {
        create_table_from_scratch(current::entire_table(), liver)?;
        write_schema_version(liver, CURRENT_VERSION.to_int())?;
        return Ok(());
    }

    let stored_version = read_stored_schema_version(liver)?;
    let version_the_db_is_on = match stored_version {
        None => SchemaVersion::Version0,
        Some(stored_number) => SchemaVersion::from_int(stored_number).ok_or_else(|| {
            DbError::BadCode(format!(
                "migration/main_for_bringing_the_db_to_the_newest_schema_version.rs, bring_the_db_to_the_newest_schema_version: stored schema version {stored_number} is not a known version"
            ))
        })?,
    };

    let newest_version = update_until_newest_version(version_the_db_is_on, liver)?;
    if stored_version != Some(newest_version.to_int()) {
        write_schema_version(liver, newest_version.to_int())?;
    }
    Ok(())
}
