use crate::{allowed_requests::exp_and_import, telephone::Telephone};
use db_core::db::{db_actions_for_drift, operations_love_letters, operations_pages};
use db_wrapper::android_mascot::LiveForever;
use protocol::error::DbError;
use protocol::serialization::Convert;
use queue::WhereTheRequestCameFrom;
use server_errors::{ErrorDetails, ServErr};
use server_protocol::{Request, UnsentLetter};
use std::sync::{Arc, Mutex};

use super::{
    ack, get_all_yrs_pages, get_current_drift, get_my_unsent_letters, get_page_fingerprints,
    get_pages_by_ids, get_reconcile_version, import_pages, login, reconcile_letters, register,
    reset_world, send_love_letter, wipe_dataset, get_unapplied_letter_targets,
};

pub fn err_bytes(e: ServErr) -> Vec<u8> {
    let wrapped: Result<(), ServErr> = Err(e);
    wrapped.to_payload()
}

/// Take the db lock, or refuse the request if it is poisoned.
///
/// `state.lock().unwrap()` panics on a poisoned mutex, and a mutex is poisoned
/// by any panic that happens while a guard is held. So one panic anywhere in a
/// handler that held the lock turned every later request into a panic on the
/// same line — the server stayed up answering nothing, which reads as the
/// client's problem. The panic is already logged by the task that took it; what
/// happens afterwards has to be a refusal the client can see.
///
/// Poisoning is not recovered from. A guard is still obtainable with
/// `into_inner`, but the panic may have left the connection mid-transaction, and
/// handing that to the next request is how a bad state gets written to disk.
pub fn lock_db(
    state: &Arc<Mutex<LiveForever>>,
) -> Result<std::sync::MutexGuard<'_, LiveForever>, ServErr> {
    state.lock().map_err(|poisoned| {
        ServErr::ServerError(ErrorDetails {
            err_msg: format!(
                "the db mutex is poisoned, so the server has stopped serving requests: {poisoned}"
            ),
            file: file!().to_string(),
            method: "allowed_requests::lock_db".to_string(),
            probable_cause: "a previous request panicked while holding the db lock".to_string(),
        })
    })
}

/// Read every letter still rowed for `user_name`, oldest id first. Used
/// by both the login notify (the socket then pulls) and the
/// GetMyUnsentLetters pull.
pub fn unsent_letters_for_user(
    liver: &LiveForever,
    user_name: &str,
) -> Result<Vec<UnsentLetter>, DbError> {
    let ids = operations_love_letters::get_unsent_letter_ids_for_user(liver, user_name)?;
    let mut letters = Vec::with_capacity(ids.len());
    for id in ids {
        let bytes = operations_love_letters::get_letter(liver, id)?;
        letters.push(UnsentLetter {
            letter_id: id,
            love_letter: bytes,
        });
    }
    Ok(letters)
}

/// Register and login are how a client learns the current drift version,
/// so they can't be checked against one. A request the socket submits on
/// its own behalf (the internal pull) has no client and no version to
/// check. Everything else must match or be refused.
fn refuse_if_the_client_is_on_a_stale_drift_version(
    msg_request: &Request,
    where_the_request_came_from: &WhereTheRequestCameFrom,
    state: &Arc<Mutex<LiveForever>>,
) -> Option<ServErr> {
    // Exempt: register/login/get-current are how a client learns the
    // version. GetPageFingerprints and GetPagesByIds are reads a stale
    // client needs to run reconcile. ReconcileLetters checks its own
    // claimed target version inside the handler. WipeDataset is exempt
    // because the client that wants to adopt itself onto the server is
    // stale by definition, and the wipe mints a new version itself.
    if matches!(
        msg_request,
        Request::Register
            | Request::Login
            | Request::GetCurrentDrift
            | Request::GetPageFingerprints
            | Request::GetPagesByIds
            | Request::ReconcileLetters
            | Request::GetReconcileVersion
            | Request::ImportPages
            | Request::ListExportZips
            | Request::WipeDataset
            | Request::ResetWorld
            | Request::GetUnappliedLetterTargets
    ) {
        return None;
    }
    let WhereTheRequestCameFrom::FromAClient(client_version) = where_the_request_came_from else {
        return None;
    };
    let Some(client_version) = client_version.as_deref() else {
        return Some(ServErr::DriftVersionMismatch);
    };
    let current = {
        let db_wrapper = match lock_db(state) {
            Ok(guard) => guard,
            Err(e) => return Some(e),
        };
        match db_actions_for_drift::get_current(&db_wrapper) {
            Ok(Some(dv)) => dv.version,
            Ok(None) => {
                return Some(ServErr::ServerError(ErrorDetails {
                    err_msg: "server has no drift_version row".to_string(),
                    file: file!().to_string(),
                    method: "core::refuse_if_the_client_is_on_a_stale_drift_version".to_string(),
                    probable_cause: "ensure_minted didn't run at startup".to_string(),
                }));
            }
            Err(e) => return Some(ServErr::DbErrorContainer(e)),
        }
    };
    if client_version != &current {
        return Some(ServErr::DriftVersionMismatch);
    }
    None
}

pub async fn do_request(
    msg_request: &Request,
    msg_content: Vec<u8>,
    state: &Arc<Mutex<LiveForever>>,
    telephone: &Telephone,
    socket_id: u64,
    where_the_request_came_from: WhereTheRequestCameFrom,
) -> Vec<u8> {
    let user_name = telephone.user_of(socket_id).await;
    let logged_in = user_name.is_some();

    if !logged_in && !matches!(msg_request, Request::Register | Request::Login) {
        return err_bytes(ServErr::RejectedBecause("not logged in".to_string()));
    }

    if let Some(e) = refuse_if_the_client_is_on_a_stale_drift_version(
        msg_request,
        &where_the_request_came_from,
        state,
    ) {
        return err_bytes(e);
    }

    let sender = user_name.as_deref();

    match msg_request {
        Request::Register => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            register::register_user(msg_content, &db_wrapper)
        }
        Request::GetAllYrsPages => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            get_all_yrs_pages::send_all_pages(msg_content, &db_wrapper)
        }
        Request::Ack => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            ack::acknowledge_letter(msg_content, &db_wrapper, sender)
        }
        Request::GetMyUnsentLetters => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            get_my_unsent_letters::send_unsent_letters(msg_content, &db_wrapper, sender)
        }
        Request::GetUnappliedLetterTargets => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            get_unapplied_letter_targets::send_unapplied_letter_targets(&db_wrapper, sender)
        }
        Request::Login => login::log_in(msg_content, state, telephone, socket_id).await,
        Request::SendLoveLetter => {
            send_love_letter::main_for_accepting_a_letter(msg_content, state, telephone, sender)
                .await
        }
        Request::WipeDataset => {
            wipe_dataset::wipe_dataset(msg_content, state, telephone, socket_id).await
        }
        Request::ResetWorld => reset_world::reset_world(state, telephone).await,
        Request::GetCurrentDrift => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            get_current_drift::get_current_drift(msg_content, &db_wrapper)
        }
        Request::GetPageFingerprints => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            get_page_fingerprints::get_page_fingerprints(msg_content, &db_wrapper)
        }
        Request::GetPagesByIds => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            get_pages_by_ids::get_pages_by_ids(msg_content, &db_wrapper)
        }
        Request::ReconcileLetters => {
            reconcile_letters::reconcile_letters(msg_content, state, telephone, sender).await
        }
        Request::GetReconcileVersion => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            get_reconcile_version::get_reconcile_version(msg_content, &db_wrapper)
        }
        Request::Export => {
            let db_wrapper = match lock_db(state) {
                Ok(guard) => guard,
                Err(e) => return err_bytes(e),
            };
            exp_and_import::export_all_pages(&db_wrapper)
        }
        Request::ImportPages => import_pages::import_pages(msg_content),
        Request::ListExportZips => exp_and_import::list_export_zips(),
    }
}

pub use operations_pages::StoredPage;
