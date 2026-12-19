use leptos::prelude::{GetUntracked, Set};
use protocol::error::DbError;
use protocol::serialization::Convert;
use server_protocol::ServErr;
use server_protocol::{LoginPayload, LoginReply, RegisterPayload, Request};
use shared_internals::RouterHandle;

use crate::db::{cached_ids, key_value_storage_db_actions};
use crate::leptos_components::small_components::popup::show_popup;

const SERVER_NAME_KEY: &str = "server_user_name";
const USER_ID_KEY: &str = "user_id";

pub async fn login(router: &RouterHandle) -> Result<(), String> {
    let Some(setup_name) = cached_ids::USER_ID.get_untracked() else {
        return Err("USER_ID not set".to_string());
    };
    if setup_name.is_empty() {
        return Err("USER_ID is empty".to_string());
    }

    let saved_now = read_saved_name().await?;
    web_log(format!(
        "login start: USER_ID={setup_name:?} saved_name={saved_now:?}"
    ));

    if let Some(saved) = saved_now {
        match try_login(router, &saved).await? {
            LoginOutcome::Ok(reply) => {
                web_log(format!("saved name {saved:?} still on server"));
                compare_drift_and_maybe_enter_lonewolf(&reply).await?;
                if crate::plexget_conn_state_untracked() == super::ConnState::LoggingIn {
                    crate::plexset_conn_state(super::ConnState::Connected);
                }
                return Ok(());
            }
            LoginOutcome::NoSuchUser => {
                web_log(format!(
                    "saved name {saved:?} is gone from server; clearing it and registering"
                ));
                leptos::logging::warn!(
                    "saved server name {saved:?} doesn't exist on server; clearing and re-registering"
                );
                clear_saved_name().await?;
                if let Err(e) = super::main_for_receiving_spontaneous_love_letters_from_server::clear_seen_server_letters().await {
                    leptos::logging::warn!("clear_seen_server_letters: {e:?}");
                }
            }
            LoginOutcome::Other(msg) => return Err(msg),
        }
    }

    web_log(format!("registering {setup_name:?}"));
    // Right after a world reset the server may still be registering this
    // same name for us on a reconnect that raced the wipe's reload. Give
    // it a moment and try once more before treating the name as taken.
    let mut register_outcome = try_register(router, &setup_name).await?;
    if matches!(register_outcome, RegisterOutcome::AlreadyRegistered) {
        web_log(format!(
            "register {setup_name:?} refused: already registered, retrying in 500ms"
        ));
        gloo_timers::future::TimeoutFuture::new(500).await;
        register_outcome = try_register(router, &setup_name).await?;
    }
    match register_outcome {
        RegisterOutcome::Ok => {
            web_log(format!("register {setup_name:?} ok; saving name"));
            save_name(&setup_name).await?;
            match try_login(router, &setup_name).await? {
                LoginOutcome::Ok(reply) => {
                    compare_drift_and_maybe_enter_lonewolf(&reply).await?;
                    if crate::plexget_conn_state_untracked() == super::ConnState::LoggingIn {
                        crate::plexset_conn_state(super::ConnState::Connected);
                    }
                    Ok(())
                }
                other => Err(format!("login after register failed: {other:?}")),
            }
        }
        RegisterOutcome::AlreadyRegistered => {
            web_log(format!(
                "register {setup_name:?} refused: already registered on server"
            ));
            show_popup(format!(
                "Server says '{}' is already taken. Open /setup to pick a different name (like '{}-1'), then reload the page.",
                setup_name, setup_name
            ));
            clear_user_id().await?;
            Err(format!(
                "server name '{}' is already taken; pick a different one in /setup",
                setup_name
            ))
        }
        RegisterOutcome::Other(msg) => Err(msg),
    }
}

#[derive(Debug)]
enum LoginOutcome {
    Ok(LoginReply),
    NoSuchUser,
    Other(String),
}

async fn try_login(router: &RouterHandle, name: &str) -> Result<LoginOutcome, String> {
    let payload = LoginPayload {
        user_name: name.to_string(),
    };
    let bytes = router
        .send_request(Request::Login, payload.to_payload())
        .await
        .map_err(|e| format!("login request: {e:?}"))?;
    let result: Result<LoginReply, ServErr> =
        Convert::un_payloadify(&bytes).map_err(|e| format!("decode login reply: {e:?}"))?;
    match result {
        Ok(reply) => Ok(LoginOutcome::Ok(reply)),
        Err(ServErr::DbErrorContainer(DbError::IllegalInput(msg)))
            if msg.contains("no such user") =>
        {
            Ok(LoginOutcome::NoSuchUser)
        }
        Err(e) => Ok(LoginOutcome::Other(format!("login failed: {e:?}"))),
    }
}

#[derive(Debug)]
enum RegisterOutcome {
    Ok,
    AlreadyRegistered,
    Other(String),
}

async fn try_register(router: &RouterHandle, name: &str) -> Result<RegisterOutcome, String> {
    let payload = RegisterPayload {
        user_name: name.to_string(),
    };
    let bytes = router
        .send_request(Request::Register, payload.to_payload())
        .await
        .map_err(|e| format!("register request: {e:?}"))?;
    let result: Result<(), ServErr> =
        Convert::un_payloadify(&bytes).map_err(|e| format!("decode register reply: {e:?}"))?;
    match result {
        Ok(()) => Ok(RegisterOutcome::Ok),
        Err(ServErr::RejectedBecause(msg)) if msg.contains("already registered") => {
            Ok(RegisterOutcome::AlreadyRegistered)
        }
        Err(e) => Ok(RegisterOutcome::Other(format!("register failed: {e:?}"))),
    }
}

async fn compare_drift_and_maybe_enter_lonewolf(reply: &LoginReply) -> Result<(), String> {
    let stored = key_value_storage_db_actions::get_client_drift_version()
        .await
        .map_err(|e| format!("get_client_drift_version: {e:?}"))?;

    match stored {
        None => {
            key_value_storage_db_actions::set_client_drift_version(&reply.drift_version)
                .await
                .map_err(|e| format!("set_client_drift_version: {e:?}"))?;
            shared_internals::set_drift_version(reply.drift_version.clone());
            let _ = key_value_storage_db_actions::set_should_i_drift_popup(true).await;
        }
        Some(v) if v == reply.drift_version => {
            shared_internals::set_drift_version(reply.drift_version.clone());
            let _ = key_value_storage_db_actions::set_should_i_drift_popup(true).await;
        }
        Some(_) => {
            let reason = if reply.drift_reason.is_empty() {
                None
            } else {
                Some(reply.drift_reason.clone())
            };
            super::enter_lonewolf(reason);
        }
    }
    Ok(())
}

async fn read_saved_name() -> Result<Option<String>, String> {
    let v = key_value_storage_db_actions::read_key_value_from_db(SERVER_NAME_KEY)
        .await
        .map_err(|e| format!("read server_user_name: {e:?}"))?;
    Ok(v.filter(|s| !s.is_empty()))
}

async fn save_name(name: &str) -> Result<(), String> {
    key_value_storage_db_actions::write_key_value_to_db(SERVER_NAME_KEY, name)
        .await
        .map_err(|e| format!("save server_user_name: {e:?}"))
}

async fn clear_saved_name() -> Result<(), String> {
    key_value_storage_db_actions::write_key_value_to_db(SERVER_NAME_KEY, "")
        .await
        .map_err(|e| format!("clear server_user_name: {e:?}"))
}

async fn clear_user_id() -> Result<(), String> {
    key_value_storage_db_actions::write_key_value_to_db(USER_ID_KEY, "")
        .await
        .map_err(|e| format!("clear user_id: {e:?}"))?;
    cached_ids::USER_ID.set(None);
    Ok(())
}

fn web_log(msg: String) {
    web_sys::console::warn_1(&format!("[login] {msg}").into());
}

