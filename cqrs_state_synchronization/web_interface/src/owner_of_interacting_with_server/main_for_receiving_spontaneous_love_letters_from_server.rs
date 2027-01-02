use std::collections::HashSet;
use std::sync::{LazyLock, Mutex};

use client_table_blueprints::{tbl_pages, tbl_seen_server_letters};
use futures_channel::mpsc::{UnboundedReceiver, UnboundedSender, unbounded};
use futures_util::{FutureExt, StreamExt};
use leptos::prelude::*;
use leptos::task::spawn_local;
use love_letter::deserialize_love_letter;
use protocol::error::DbError;
use protocol::payload::{
    DeleteAllRowsIn, GetDataIn, InsertDataIn, SelectArgument, SelectArguments,
};
use protocol::schema_helper::DestructDbReturnCol;
use protocol::serialization::Convert;
use server_protocol::ServErr;
use server_protocol::{
    AckPayload, GetAllYrsPagesPayload, GetMyUnsentLettersPayload, PageRow, Request, UnsentLetter,
};
use shared_internals::RouterHandle;
use web_internal_db::db_helper;

use crate::db::key_value_storage_db_actions;
use crate::db::main_send_unsent_love_letters::main_send_unsent_love_letters;
use crate::db::reads_wrapper::pages::page_exists;
use crate::leptos_components::small_components::popup::show_popup;
use crate::page_state::OpenPages;

use super::letters_waiting_to_be_applied::LettersWaitingToBeApplied;
use super::main_for_applying_love_letter_from_server_to_app::{ApplyError, apply_letter};
use super::main_for_asking_how_many_changes_are_unapplied::{
    ask_if_this_letter_is_news, ask_server_how_many_changes_are_unapplied,
};
use crate::complex_state::unapplied_letters::plexset_letter_as_applied;

pub static STARTED_FRESH: LazyLock<ArcRwSignal<bool>> = LazyLock::new(|| ArcRwSignal::new(false));

pub static MENU_TICK: LazyLock<ArcRwSignal<u32>> = LazyLock::new(|| ArcRwSignal::new(0));

static SEEN_IDS: LazyLock<Mutex<HashSet<i64>>> = LazyLock::new(|| Mutex::new(HashSet::new()));

static START_OVER_FRESH_ATTEMPTED: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

pub fn spawn_task_for_receiving_socket_messages(
    router: RouterHandle,
    rx_take_love_letter_from_server_and_process_it: UnboundedReceiver<(UnsentLetter, String)>,
    rx_hear_that_socket_reconnected_so_we_can_relogin: UnboundedReceiver<()>,
    open: OpenPages,
) {
    spawn_local(async move {
        task_for_receiving_socket_messages(
            router,
            rx_take_love_letter_from_server_and_process_it,
            rx_hear_that_socket_reconnected_so_we_can_relogin,
            open,
        )
        .await;
    });
}

pub fn make_letters_channel() -> (
    UnboundedSender<(UnsentLetter, String)>,
    UnboundedReceiver<(UnsentLetter, String)>,
) {
    unbounded()
}

pub async fn clear_seen_server_letters() -> Result<(), DbError> {
    db_helper::delete_all_rows(DeleteAllRowsIn {
        table_name: tbl_seen_server_letters::TABLE_NAME.to_string(),
    })
    .await?;
    Ok(())
}

async fn task_for_receiving_socket_messages(
    router: RouterHandle,
    mut rx_take_love_letter_from_server_and_process_it: UnboundedReceiver<(UnsentLetter, String)>,
    mut rx_hear_that_socket_reconnected_so_we_can_relogin: UnboundedReceiver<()>,
    open: OpenPages,
) {
    if let Err(e) = load_seen_from_db().await {
        leptos::logging::warn!("load_seen_from_db: {e:?}");
    }

    let mut waiting = LettersWaitingToBeApplied::default();

    loop {
        let reconnected = if waiting.is_empty() {
            // Nothing to apply, so sleep until something arrives.
            let next_item = rx_take_love_letter_from_server_and_process_it.next();
            let next_reconnect = rx_hear_that_socket_reconnected_so_we_can_relogin.next();
            match futures_util::future::select(next_item, next_reconnect).await {
                futures_util::future::Either::Left((item, _)) => match item {
                    Some((letter, drift_version)) => {
                        waiting.push(letter, drift_version);
                        false
                    }
                    None => break,
                },
                futures_util::future::Either::Right((_, _)) => true,
            }
        } else {
            matches!(
                rx_hear_that_socket_reconnected_so_we_can_relogin
                    .next()
                    .now_or_never(),
                Some(Some(()))
            )
        };

        if reconnected {
            // Logging in now could register our name and then lose it to the reload.
            if crate::complex_state::world_reset::plexget_world_reset_wipe_started() {
                continue;
            }
            if let Err(e) = super::main_for_login_and_registration::login(&router).await {
                leptos::logging::error!("login: {e}");
                show_popup(format!("login failed: {e}"));
                crate::plexset_conn_state(super::ConnState::FailedToConnect);
                continue;
            }
            ask_server_how_many_changes_are_unapplied(&router).await;
            main_send_unsent_love_letters();
            if let Err(e) = start_over_fresh_guard(&router, open).await {
                leptos::logging::error!("start_over_fresh failed: {e:?}");
                show_popup(format!("start_over_fresh failed: {e:?}"));
            }
            match pull_unsent(&router).await {
                Ok((letters, drift_version)) => {
                    for item in letters {
                        waiting.push(item, drift_version.clone());
                    }
                }
                Err(e) => leptos::logging::warn!("pull failed: {e:?}"),
            }
        }

        // Take in everything that has already arrived before choosing.
        while let Some(Some((letter, drift_version))) =
            rx_take_love_letter_from_server_and_process_it
                .next()
                .now_or_never()
        {
            waiting.push(letter, drift_version);
        }

        if let Some((letter, drift_version)) = waiting.take_next(open) {
            if !handle_one(open, &router, &mut waiting, letter, drift_version).await {
                return;
            }
        }
    }
    leptos::logging::warn!("receive worker exiting: socket channel closed");
}

async fn start_over_fresh_guard(router: &RouterHandle, open: OpenPages) -> Result<(), DbError> {
    use std::sync::atomic::Ordering;

    if START_OVER_FRESH_ATTEMPTED.load(Ordering::Relaxed) {
        leptos::logging::log!("bootstrap skipped: already attempted this page session");
        return Ok(());
    }
    if !super::sync_may_run() {
        // Gated: don't burn the flag, try again next reconnect.
        leptos::logging::log!(
            "bootstrap skipped: sync_may_run false, state {:?}",
            crate::plexget_conn_state_untracked()
        );
        return Ok(());
    }
    let has_pages = local_db_has_pages().await?;
    leptos::logging::log!("bootstrap check: local_db_has_pages = {has_pages}");
    if has_pages {
        // Already have data on this page session; nothing to do.
        START_OVER_FRESH_ATTEMPTED.store(true, Ordering::Relaxed);
        return Ok(());
    }

    start_over_fresh(router, open).await?;
    START_OVER_FRESH_ATTEMPTED.store(true, Ordering::Relaxed);
    STARTED_FRESH.set(true);
    Ok(())
}

async fn start_over_fresh(router: &RouterHandle, open: OpenPages) -> Result<(), DbError> {
    let bytes = router
        .send_request(Request::GetAllYrsPages, Vec::new())
        .await
        .map_err(|e| DbError::BadCode(format!("GetAllYrsPages: {e:?}")))?;
    let payload: Result<GetAllYrsPagesPayload, ServErr> = Convert::un_payloadify(&bytes)
        .map_err(|e| DbError::BadCode(format!("decode pages: {e:?}")))?;
    let payload = payload.map_err(|e| DbError::BadCode(format!("server refused pages: {e:?}")))?;

    for row in payload.pages {
        apply_bootstrap_row(open, row).await?;
    }
    Ok(())
}

async fn apply_bootstrap_row(open: OpenPages, row: PageRow) -> Result<(), DbError> {
    let is_disabled = !page_status_is_active(&row.page_status);

    let exists = page_exists(row.page_id.clone()).await?;

    if !exists {
        let letter = love_letter::LoveLetter::CreateNewPage {
            page_id: row.page_id.clone(),
            is_main_menu_page: row.is_main_menu_page == "true",
            snapshot_of_edit: row.blobbed_page,
        };
        apply_letter(open, letter)
            .await
            .map_err(apply_error_to_db_error)?;
        if is_disabled {
            let letter = love_letter::LoveLetter::DisablePage {
                page_id: row.page_id.clone(),
            };
            apply_letter(open, letter)
                .await
                .map_err(apply_error_to_db_error)?;
        }
    } else {
        let letter = love_letter::LoveLetter::EditBlock {
            text_edit: my_yrs_lib::TextEdit::Insert {
                text: String::new(),
                position: 0,
            },
            edit_target: my_yrs_lib::EditTarget::Text,
            target_page_id: row.page_id.clone(),
            block_id: String::new(),
            snapshot_of_edit: row.blobbed_page,
        };
        apply_letter(open, letter)
            .await
            .map_err(apply_error_to_db_error)?;
        if is_disabled {
            let letter = love_letter::LoveLetter::DisablePage {
                page_id: row.page_id.clone(),
            };
            apply_letter(open, letter)
                .await
                .map_err(apply_error_to_db_error)?;
        }
    }
    MENU_TICK.update(|n| *n = n.wrapping_add(1));
    Ok(())
}

fn page_status_is_active(status: &str) -> bool {
    status != "true"
}

fn apply_error_to_db_error(e: ApplyError) -> DbError {
    match e {
        ApplyError::UnknownPage(p) => {
            DbError::IllegalInput(format!("start_over_fresh: unknown page {p}"))
        }
        ApplyError::Gated => DbError::BadCode("start_over_fresh: gated".to_string()),
        ApplyError::Fatal(c) => DbError::BadCode(format!("start_over_fresh apply: {c:?}")),
    }
}

async fn local_db_has_pages() -> Result<bool, DbError> {
    let out = db_helper::get_data(GetDataIn {
        table_name: tbl_pages::TABLE_NAME.into(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec![tbl_pages::PAGE_ID.name.to_string()],
    })
    .await?;
    Ok(!out.rows.is_empty())
}

async fn pull_unsent(router: &RouterHandle) -> Result<(Vec<UnsentLetter>, String), DbError> {
    let bytes = router
        .send_request(Request::GetMyUnsentLetters, Vec::new())
        .await
        .map_err(|e| DbError::BadCode(format!("GetMyUnsentLetters: {e:?}")))?;
    let payload: Result<GetMyUnsentLettersPayload, ServErr> = Convert::un_payloadify(&bytes)
        .map_err(|e| DbError::BadCode(format!("decode unsent: {e:?}")))?;
    payload
        .map(|p| (p.letters, p.drift_version))
        .map_err(|e| DbError::BadCode(format!("server refused unsent: {e:?}")))
}

async fn handle_one(
    open: OpenPages,
    router: &RouterHandle,
    waiting: &mut LettersWaitingToBeApplied,
    item: UnsentLetter,
    letter_drift_version: String,
) -> bool {
    // Before the gate, so a lonewolf client still sees the count grow.
    ask_if_this_letter_is_news(router, item.letter_id).await;

    if !super::sync_may_run() {
        return true;
    }

    if !letter_is_on_our_drift_version(item.letter_id, &letter_drift_version).await {
        return true;
    }

    if SEEN_IDS.lock().unwrap().contains(&item.letter_id) {
        send_ack(router, item.letter_id).await;
        return true;
    }
    SEEN_IDS.lock().unwrap().insert(item.letter_id);

    let letter = match deserialize_love_letter(item.love_letter) {
        Ok(l) => l,
        Err(e) => {
            leptos::logging::error!("decode letter {}: {e}", item.letter_id);
            return true;
        }
    };

    let created_new_page = matches!(letter, love_letter::LoveLetter::CreateNewPage { .. });

    match apply_letter(open, letter).await {
        Ok(outcome) => {
            if let Err(e) = persist_seen(item.letter_id).await {
                leptos::logging::warn!("persist_seen {}: {e:?}", item.letter_id);
            }
            send_ack(router, item.letter_id).await;
            let _ = outcome.changed;
            MENU_TICK.update(|n| *n = n.wrapping_add(1));
            if created_new_page {
                if let Ok((more, next_drift_version)) = pull_unsent(router).await {
                    for extra in more {
                        waiting.push(extra, next_drift_version.clone());
                    }
                }
            }
            true
        }
        Err(ApplyError::UnknownPage(pid)) => {
            leptos::logging::warn!(
                "letter {} targets unknown page {pid}; leaving unacked",
                item.letter_id
            );
            SEEN_IDS.lock().unwrap().remove(&item.letter_id);
            true
        }
        Err(ApplyError::Gated) => {
            SEEN_IDS.lock().unwrap().remove(&item.letter_id);
            true
        }
        Err(ApplyError::Fatal(e)) => {
            leptos::logging::error!("apply letter {}: {e:?}", item.letter_id);
            show_popup(
                "Data problem while receiving an edit. Copy anything you're afraid of losing, then reload."
                    .to_string(),
            );
            false
        }
    }
}

async fn letter_is_on_our_drift_version(letter_id: i64, letter_drift_version: &str) -> bool {
    let our_version = match key_value_storage_db_actions::get_client_drift_version().await {
        Ok(v) => v,
        Err(e) => {
            leptos::logging::error!("couldn't read our drift version: {e:?}");
            return false;
        }
    };
    let accepts = our_version.as_deref() == Some(letter_drift_version);
    if !accepts {
        leptos::logging::warn!(
            "letter {letter_id} arrived on drift version {letter_drift_version:?} but we're on {our_version:?} - dropping",
        );
    }
    accepts
}

async fn send_ack(router: &RouterHandle, letter_id: i64) {
    let payload = AckPayload { letter_id };
    let payload_bytes = payload.to_payload();
    let router = router.clone();
    spawn_local(async move {
        let Ok(bytes) = router.send_request(Request::Ack, payload_bytes).await else {
            return;
        };
        let reply: Result<Result<(), ServErr>, _> = Convert::un_payloadify(&bytes);
        if matches!(reply, Ok(Ok(()))) {
            plexset_letter_as_applied(letter_id);
        }
    });
}

async fn load_seen_from_db() -> Result<(), DbError> {
    let out = db_helper::get_data(GetDataIn {
        table_name: tbl_seen_server_letters::TABLE_NAME.into(),
        arguments: SelectArguments::Single(SelectArgument::All),
        columns_to_read: vec![tbl_seen_server_letters::LETTER_ID.name.to_string()],
    })
    .await?;
    let mut seen = SEEN_IDS.lock().unwrap();
    seen.clear();
    for row in out.rows {
        if let Some(col) = row.cols.into_iter().next() {
            if let Ok(Some(id)) = tbl_seen_server_letters::LETTER_ID.try_destruct_db_col(col) {
                seen.insert(id);
            }
        }
    }
    Ok(())
}

async fn persist_seen(id: i64) -> Result<(), DbError> {
    db_helper::insert_data(InsertDataIn {
        table_name: tbl_seen_server_letters::TABLE_NAME.into(),
        values: tbl_seen_server_letters::new_seen_server_letter_row(id),
    })
    .await?;
    Ok(())
}
