pub mod db_actions_for_schema_version_table;
pub mod helpers;
pub mod main_for_bringing_the_db_to_the_newest_schema_version;
pub mod schema_versions;
pub mod schemas;
pub mod update_from_old_schema;

#[cfg(test)]
mod test;