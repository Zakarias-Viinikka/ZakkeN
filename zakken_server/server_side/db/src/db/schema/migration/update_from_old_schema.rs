use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;

use crate::db::schema::migration::schema_versions::SchemaVersion;
use crate::db::schema::migration::schemas::version1;

pub fn update_until_newest_version(
    mut current: SchemaVersion,
    liver: &LiveForever,
) -> Result<SchemaVersion, DbError> {
    loop {
        let next = update_once(current, liver)?;
        if next == current {
            return Ok(next);
        }
        current = next;
    }
}

pub fn update_once(current: SchemaVersion, liver: &LiveForever) -> Result<SchemaVersion, DbError> {
    match current {
        SchemaVersion::Version0 => {
            version1::update_from_old_version(liver)?;
            Ok(SchemaVersion::Version1)
        }
        SchemaVersion::Version1 => Ok(SchemaVersion::Version1),
    }
}
