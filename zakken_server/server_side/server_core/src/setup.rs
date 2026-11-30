use crate::logging::log;
use db_wrapper::android_mascot::LiveForever;
use db_core::{
    db::{
        operations_key_value, operations_logs, operations_love_letters, operations_pages,
        user_registration,
    },
    personal_db_wrapper,
};
use std::sync::{Arc, Mutex};

/// Open the db and create every table the server needs, if missing.
///
/// Returns None (after logging) if the db can't be opened or any table can't be
/// created. Both are fatal: a server missing a table starts, answers requests,
/// and fails the first one that touches the missing table, which looks like a
/// client bug rather than a failed start. `main` exits non-zero on None so the
/// e2e orchestrator sees a failed start instead of a clean shutdown.
pub fn setup_db() -> Option<Arc<Mutex<LiveForever>>> {
    let liver = match personal_db_wrapper::new_liver() {
        Ok(l) => l,
        Err(e) => {
            log("server", format!("failed to open db: {e:?}"));
            return None;
        }
    };
    if let Err(e) = user_registration::create_table_if_not_exist(&liver) {
        log(
            "server",
            format!("failed to create registered_users: {e:?}"),
        );
        return None;
    }
    if let Err(e) = operations_love_letters::create_tables_if_not_exist(&liver) {
        log(
            "server",
            format!("failed to create love letter tables: {e:?}"),
        );
        return None;
    }
    if let Err(e) = operations_pages::create_table_if_not_exist(&liver) {
        log("server", format!("failed to create pages: {e:?}"));
        return None;
    }
    if let Err(e) = operations_logs::create_table_if_not_exist(&liver) {
        log("server", format!("failed to create logs: {e:?}"));
        return None;
    }
    if let Err(e) = operations_key_value::create_table_if_not_exist(&liver) {
        log(
            "server",
            format!("failed to create key_value_storage: {e:?}"),
        );
        return None;
    }
    if let Err(e) = db_core::db::db_actions_for_drift::create_table_if_not_exist(&liver) {
        log(
            "server",
            format!("failed to create drift_version: {e:?}"),
        );
        return None;
    }
    match db_core::db::db_actions_for_drift::ensure_minted(&liver) {
        Ok(dv) => {
            log("server", format!("drift_version: {}", dv.version));
        }
        Err(e) => {
            log("server", format!("couldn't mint drift_version: {e:?}"));
            return None;
        }
    }

    // Bump the session id before anything else runs, so every log row
    // written this run carries it.
    match db_core::db::operations_key_value::bump_session_id(&liver) {
        Ok(id) => crate::logging::install_session_id(id.to_string()),
        Err(e) => {
            log("server", format!("couldn't bump session id: {e:?}"));
            crate::logging::install_session_id("unknown".to_string());
        }
    }

    Some(Arc::new(Mutex::new(liver)))
}