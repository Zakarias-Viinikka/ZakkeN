//! Proves the migration chain turns a version 0 database into exactly
//! the shape a fresh database gets, and that the pages column really
//! ends up text with usable values.

use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;
use protocol::payload::{
    CheckTableIn, ColumnValue, GetDataIn, InsertDataIn, SelectArgument, SelectArguments,
};
use protocol::row_col::Col;

use crate::db::schema::migration::helpers::create_table_from_scratch;
use crate::db::schema::migration::main_for_bringing_the_db_to_the_newest_schema_version::bring_the_db_to_the_newest_schema_version;
use crate::db::schema::migration::schema_versions::CURRENT_VERSION;
use crate::db::schema::migration::schemas::{current, version0};

fn temp_db_path(tag: &str) -> String {
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let path = std::env::temp_dir().join(format!(
        "zakken_migration_test_{tag}_{}_{nanos}.sqlite",
        std::process::id()
    ));
    path.to_string_lossy().to_string()
}

fn table_shape(liver: &LiveForever, table_name: &str) -> Result<Vec<(i64, String, String, bool, Option<String>, bool)>, DbError> {
    let out = liver.check_table(CheckTableIn {
        table_name: table_name.to_string(),
    })?;
    Ok(out
        .columns
        .into_iter()
        .map(|c| {
            (
                c.cid,
                c.name,
                c.type_name,
                c.not_null,
                c.default_value,
                c.primary_key,
            )
        })
        .collect())
}

#[test]
fn migrating_a_version_0_database_matches_a_fresh_one() -> Result<(), DbError> {
    let old_path = temp_db_path("old");
    let fresh_path = temp_db_path("fresh");

    let result = run_both(&old_path, &fresh_path);

    let _ = std::fs::remove_file(&old_path);
    let _ = std::fs::remove_file(&fresh_path);

    result
}

fn run_both(old_path: &str, fresh_path: &str) -> Result<(), DbError> {
    let old_db = LiveForever::new(old_path)?;
    create_table_from_scratch(version0::entire_table(), &old_db)?;
    seed_one_page_with_blob_status(&old_db)?;

    bring_the_db_to_the_newest_schema_version(&old_db)?;

    let fresh_db = LiveForever::new(fresh_path)?;
    bring_the_db_to_the_newest_schema_version(&fresh_db)?;

    for table in current::entire_table() {
        let migrated = table_shape(&old_db, &table.table_name)?;
        let fresh = table_shape(&fresh_db, &table.table_name)?;
        assert_eq!(
            migrated, fresh,
            "table '{}' differs between migrated and fresh",
            table.table_name
        );
    }

    let disabled_value = read_page_is_disabled(&old_db, "page-1")?;
    assert_eq!(
        disabled_value, "false",
        "the migrated page should be written as not disabled"
    );

    let stored_version = read_version(&old_db)?;
    assert_eq!(stored_version, CURRENT_VERSION.to_int());

    Ok(())
}

/// The old column held a yrs blob, so the seed writes bytes rather than
/// text. The migration is expected to overwrite the value without
/// reading it.
fn seed_one_page_with_blob_status(liver: &LiveForever) -> Result<(), DbError> {
    liver.insert_data(InsertDataIn {
        table_name: "pages".to_string(),
        values: vec![
            ColumnValue {
                column_name: "page_id".to_string(),
                value: Col::Text("page-1".to_string()),
            },
            ColumnValue {
                column_name: "blobbed_page".to_string(),
                value: Col::Blob(vec![1, 2, 3]),
            },
            ColumnValue {
                column_name: "page_status".to_string(),
                value: Col::Blob(vec![4, 5, 6]),
            },
            ColumnValue {
                column_name: "version".to_string(),
                value: Col::Blob(vec![7, 8, 9]),
            },
            ColumnValue {
                column_name: "is_main_menu_page".to_string(),
                value: Col::Text("true".to_string()),
            },
        ],
    })
}

fn read_page_is_disabled(liver: &LiveForever, page_id: &str) -> Result<String, DbError> {
    let out = liver.get_data(GetDataIn {
        table_name: "pages".to_string(),
        arguments: SelectArguments::Single(SelectArgument::XEqualY {
            x: "page_id".to_string(),
            y: page_id.to_string(),
        }),
        columns_to_read: vec!["page_is_disabled".to_string()],
    })?;

    let row = out
        .rows
        .into_iter()
        .next()
        .ok_or_else(|| DbError::BadCode("seeded page is missing after migration".to_string()))?;
    let col = row
        .cols
        .into_iter()
        .next()
        .ok_or_else(|| DbError::BadCode("page_is_disabled column is missing".to_string()))?;
    match col {
        Col::Text(value) => Ok(value),
        other => Err(DbError::BadCode(format!(
            "migration/test.rs, read_page_is_disabled: page_is_disabled is not text: {other:?}"
        ))),
    }
}

fn read_version(liver: &LiveForever) -> Result<i64, DbError> {
    let out = liver.get_data(GetDataIn {
        table_name: "schema_version".to_string(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec!["version".to_string()],
    })?;

    let row = out
        .rows
        .into_iter()
        .next()
        .ok_or_else(|| DbError::BadCode("schema_version has no row".to_string()))?;
    let col = row
        .cols
        .into_iter()
        .next()
        .ok_or_else(|| DbError::BadCode("schema_version row has no columns".to_string()))?;
    match col {
        Col::Integer(version) => Ok(version),
        other => Err(DbError::BadCode(format!(
            "migration/test.rs, read_version: version is not an integer: {other:?}"
        ))),
    }
}
