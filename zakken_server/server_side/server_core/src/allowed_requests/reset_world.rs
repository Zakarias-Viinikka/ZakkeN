use crate::telephone::Telephone;
use db_core::db::{db_actions_for_drift, operations_dataset, operations_reset_world};
use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;
use protocol::serialization::Convert;
use server_errors::ServErr;
use server_protocol::{DriftSolution, LoginReply};
use std::sync::{Arc, Mutex};

use super::core::{err_bytes, lock_db};

/// Wipe every table, mint a new drift version, seed the three dev pages,
/// and tell every connected client the world was reset so it wipes itself
/// and adopts the server. The caller gets the reply first, then the push,
/// because the socket's own notify lands after its reply is sent.
pub async fn reset_world(
    state: &Arc<Mutex<LiveForever>>,
    telephone: &Telephone,
) -> Vec<u8> {
    let result: Result<LoginReply, ServErr> = {
        let db_wrapper = match lock_db(state) {
            Ok(guard) => guard,
            Err(e) => {
                return err_bytes(e);
            }
        };
        let inner: Result<LoginReply, DbError> = (|| {
            operations_dataset::wipe_dataset_tables(&db_wrapper)?;
            let dv = db_actions_for_drift::enter_new_drift_version(
                &db_wrapper,
                "the world was reset",
                Some(DriftSolution::WipeSelfAndAdoptServer),
            )?;
            operations_reset_world::seed_three_pages(&db_wrapper)?;
            Ok(LoginReply {
                drift_version: dv.version,
                drift_reason: dv.reason,
                drift_solution: dv.drift_solution,
            })
        })();
        inner.map_err(ServErr::DbErrorContainer)
    };
    if result.is_ok() {
        let told = telephone.notify_world_reset(None).await;
        crate::logging::log(
            "reset_world",
            format!("reset world done; told {told} socket(s) to close"),
        );
    }
    result.to_payload()
}
