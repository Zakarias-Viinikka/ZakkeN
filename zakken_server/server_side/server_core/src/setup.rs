use crate::logging::log;
use db_core::{
    db::schema::migration::main_for_bringing_the_db_to_the_newest_schema_version::bring_the_db_to_the_newest_schema_version,
    personal_db_wrapper,
};
use db_wrapper::android_mascot::LiveForever;
use std::sync::{Arc, Mutex};

/// Open the db and bring every table to the newest schema version.
///
/// Returns None (after logging) if the db can't be opened or the schema
/// can't be brought up to date. Both are fatal: a server with a wrong
/// schema starts, answers requests, and fails the first one that touches
/// the table, which looks like a client bug rather than a failed start.
/// `main` exits non-zero on None so the e2e orchestrator sees a failed
/// start instead of a clean shutdown.
pub fn setup_db() -> Option<Arc<Mutex<LiveForever>>> {
    let liver = match personal_db_wrapper::new_liver() {
        Ok(l) => l,
        Err(e) => {
            log("server", format!("failed to open db: {e:?}"));
            return None;
        }
    };
    if let Err(e) = bring_the_db_to_the_newest_schema_version(&liver) {
        log("server", format!("failed to bring the db to the newest schema version: {e:?}"));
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
