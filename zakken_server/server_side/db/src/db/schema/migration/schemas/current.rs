use crate::db::schema::migration::helpers::ADbTable;
use crate::db::schema::migration::schema_versions::{CURRENT_VERSION, SchemaVersion};
use crate::db::schema::migration::schemas::{version0, version1};

pub fn entire_table() -> Vec<ADbTable> {
    match CURRENT_VERSION {
        SchemaVersion::Version0 => version0::entire_table(),
        SchemaVersion::Version1 => version1::entire_table(),
    }
}
