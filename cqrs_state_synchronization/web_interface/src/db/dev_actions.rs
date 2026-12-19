use client_table_blueprints::{
    tbl_client_love_letter, tbl_every_block_in_existence, tbl_key_value_storage, tbl_pages,
    tbl_seen_server_letters,
};
use data_builder_for_operations_that_need_to_be_correct::{
    add_block, create_page, disable_page as build_disable_page,
};
use error_stuff::CqrsErr;
use executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::{
    add_block_requires_three_db_actions, disabled_page_requires_three_db_actions,
    insert_page_requires_three_db_inserts, run_in_transaction,
};

use leptos::prelude::Update;
use love_letter::{build_a_love_letter, love_letter_to_bytes, LoveLetterSketch};
use my_yrs_lib::yrs_wrapper::PositionToInsert;
use protocol::payload::DeleteAllRowsIn;
use web_internal_db::db_helper;

use crate::db::cached_ids::{current_session_id, current_user_id};
use crate::db::reads_wrapper::pages::{
    get_all_page_ids, get_page_disabled_from_pages_row, get_page_is_disabled, get_yrs_unblobbed,
    is_main_menu_page,
};
use crate::db::write_lock::WRITE_LOCK;
use crate::owner_of_interacting_with_server::reconcile_requests::{
    fetch_reconcile_version, send_reconcile_letters, wipe_dataset_and_get_new_drift_version,
};
use crate::db::writes::edit_title_for_page;
use crate::get_time;
use crate::{plexget_conn_state_untracked, plexset_conn_state};

pub async fn insert_three_pages() -> Result<(), CqrsErr> {
    let seeds: [(&str, &[&str]); 3] = [
        (
            "Grocery list",
            &["Milk", "Eggs", "Bread", "Butter", "Coffee beans"],
        ),
        (
            "Work notes",
            &[
                "Finish the report by Friday",
                "Call the client back",
                "Review PR #42",
            ],
        ),
        (
            "Ideas",
            &[
                "A notes app that syncs offline",
                "A drag-reorder UI without dependencies",
            ],
        ),
    ];

    run_in_transaction(|| async move {
        for (title, body) in seeds {
            let session_id = current_session_id();

            let everything = create_page(true, session_id.clone())?;
            let title_block_id = everything
                .blocks_to_insert
                .title_block
                .my_id_as_given_by_yrs
                .clone();
            let first_normal_id = everything
                .blocks_to_insert
                .normal_block
                .my_id_as_given_by_yrs
                .clone();
            let page_id = everything.page_to_insert.page_id.clone();
            insert_page_requires_three_db_inserts(everything).await?;

            let boss = get_yrs_unblobbed(page_id, current_user_id(), get_time()).await?;

            edit_title_for_page(
                boss.clone(),
                title_block_id,
                title.to_string(),
                session_id.clone(),
            )
            .await?;

            if let Some(first) = body.first() {
                edit_title_for_page(
                    boss.clone(),
                    first_normal_id,
                    first.to_string(),
                    session_id.clone(),
                )
                .await?;
            }

            for extra in body.iter().skip(1) {
                let ctx = add_block(
                    boss.clone(),
                    extra.to_string(),
                    String::new(),
                    PositionToInsert::AtEnd,
                    true,
                    session_id.clone(),
                    None,
                )?;
                add_block_requires_three_db_actions(ctx).await?;
            }
        }
        Ok(())
    })
    .await?;
    crate::db::main_send_unsent_love_letters::main_send_unsent_love_letters();
    crate::owner_of_interacting_with_server::MENU_TICK.update(|n| *n = n.wrapping_add(1));
    Ok(())
}

pub async fn delete_everything() -> Result<(), CqrsErr> {
    crate::complex_state::batcher_handle::flush_now().await?;
    let session_id = current_session_id();
    crate::complex_state::batcher_handle::run_exclusive(move || async move {
        let page_ids = get_all_page_ids().await?;
        run_in_transaction(move || async move {
            for page_id in page_ids {
                if get_page_is_disabled(page_id.clone()).await? {
                    continue;
                }
                let everything = build_disable_page(page_id.clone(), session_id.clone())?;
                disabled_page_requires_three_db_actions(everything).await?;
            }
            Ok(())
        })
        .await
    })
    .await?;
    crate::db::main_send_unsent_love_letters::main_send_unsent_love_letters();
    crate::owner_of_interacting_with_server::MENU_TICK.update(|n| *n = n.wrapping_add(1));
    Ok(())
}

pub async fn reset_everything() -> Result<(), CqrsErr> {
    let _guard = WRITE_LOCK.acquire().await;
    wipe_tables(&[
        tbl_pages::TABLE_NAME,
        tbl_every_block_in_existence::TABLE_NAME,
        tbl_client_love_letter::TABLE_NAME,
        tbl_seen_server_letters::TABLE_NAME,
        tbl_key_value_storage::TABLE_NAME,
    ])
    .await?;
    // The port is config, not data: a reset must not send the client back to
    // the default port, or the tester would lose the port it was given.
    crate::owner_of_interacting_with_server::server_port::set_port(
        crate::owner_of_interacting_with_server::server_port::get_port(),
    )
    .await
}

pub(crate) async fn wipe_tables(tables: &[&str]) -> Result<(), CqrsErr> {
    for table_name in tables {
        db_helper::delete_all_rows(DeleteAllRowsIn {
            table_name: table_name.to_string(),
        })
        .await?;
    }
    Ok(())
}

pub async fn wipe_local_and_pull_from_server() -> Result<(), CqrsErr> {
    let _guard = WRITE_LOCK.acquire().await;
    wipe_tables(&[
        tbl_pages::TABLE_NAME,
        tbl_every_block_in_existence::TABLE_NAME,
        tbl_client_love_letter::TABLE_NAME,
        tbl_seen_server_letters::TABLE_NAME,
    ])
    .await?;
    crate::db::key_value_storage_db_actions::delete_client_drift_version().await?;
    Ok(())
}

pub async fn bump_local_drift_version_for_testing() -> Result<(), CqrsErr> {
    let _guard = WRITE_LOCK.acquire().await;
    let now = js_sys::Date::now();
    let fake = format!("local-test-{}", now as u64);
    crate::db::key_value_storage_db_actions::set_client_drift_version(&fake).await?;
    Ok(())
}

/// Push this client's whole dataset up: wipe the server, then send every
/// local page as a CreateNewPage letter under the drift version the wipe
/// minted. A CreateNewPage letter carries the page's whole yrs snapshot,
/// so one letter per page is the entire page, blocks included. Disabled
/// pages go up too, each followed by a DisablePage letter, so every
/// client that pulls later sees them hidden instead of missing.
///
/// Returns Err(String) because the failures on this path come from the
/// server, and CqrsErr has no variant for that. `finish_reconcile` has
/// the same signature for the same reason.
pub async fn wipe_server_and_adopt_me() -> Result<(), String> {
    // write_lock.rs: flush first. No lock is held across the network
    // calls below; the local wipe at the end takes it itself.
    crate::complex_state::batcher_handle::flush_now()
        .await
        .map_err(|e| format!("flush before adopt: {e:?}"))?;

    // Build the letters before the server is wiped: each one carries the
    // page's blob, so it has to be read from the local db first.
    let user_id = current_user_id();
    let time = get_time();
    let page_ids = get_all_page_ids()
        .await
        .map_err(|e| format!("list local pages: {e:?}"))?;

    let mut letters: Vec<Vec<u8>> = Vec::new();
    for page_id in page_ids {
        let boss = get_yrs_unblobbed(page_id.clone(), user_id.clone(), time.clone())
            .await
            .map_err(|e| format!("open local page {page_id}: {e:?}"))?;
        let blob = boss
            .clone()
            .snapshot()
            .map_err(|e| format!("snapshot {page_id}: {e:?}"))?;
        let is_menu = is_main_menu_page(page_id.clone())
            .await
            .map_err(|e| format!("is_main_menu_page {page_id}: {e:?}"))?;

        letters.push(
            love_letter_to_bytes(&build_a_love_letter(
                LoveLetterSketch::CreateNewPage {
                    page_id: page_id.clone(),
                    is_main_menu_page: is_menu,
                },
                blob,
            ))
            .map_err(|e| format!("encode CreateNewPage {page_id}: {e:?}"))?,
        );

        let disabled = get_page_disabled_from_pages_row(page_id.clone())
            .await
            .map_err(|e| format!("read disabled flag of {page_id}: {e:?}"))?;
        if disabled {
            letters.push(
                love_letter_to_bytes(&build_a_love_letter(
                    LoveLetterSketch::DisablePage {
                        page_id: page_id.clone(),
                    },
                    Vec::new(),
                ))
                .map_err(|e| format!("encode DisablePage {page_id}: {e:?}"))?,
            );
        }
    }

    let target_drift_version = wipe_dataset_and_get_new_drift_version()
        .await
        .map_err(|e| format!("wipe server: {e:?}"))?;

    // Read after the wipe: wiping empties key_value_storage, so the
    // reconcile version starts over at 0.
    let target_reconcile_version = fetch_reconcile_version()
        .await
        .map_err(|e| format!("fetch reconcile version: {e:?}"))?
        .reconcile_version;

    if !letters.is_empty() {
        send_reconcile_letters(target_drift_version, target_reconcile_version, letters)
            .await
            .map_err(|e| format!("send pages to the wiped server: {e:?}"))?;
    }

    wipe_local_and_pull_from_server()
        .await
        .map_err(|e| format!("wipe self after adopt: {e:?}"))?;
    Ok(())
}

use crate::complex_state::drift_version;
pub async fn enter_lone_wolf() -> Result<(), CqrsErr> {
    //bump drift version
    drift_version::plexset_make_new_drift_version().await?;

    let next = crate::owner_of_interacting_with_server::state_after_entering_lonewolf(
        plexget_conn_state_untracked(),
    );
    plexset_conn_state(next);

    Ok(())
}
