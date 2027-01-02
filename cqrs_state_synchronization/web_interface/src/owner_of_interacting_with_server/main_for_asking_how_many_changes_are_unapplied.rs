use std::sync::atomic::{AtomicU64, Ordering};

use protocol::serialization::Convert;
use server_protocol::{GetUnappliedLetterTargetsPayload, Request, ServErr};
use shared_internals::RouterHandle;

use crate::complex_state::unapplied_letters::{
    plexget_letter_is_known_untracked, plexset_unapplied_letter_targets,
};

const MIN_MS_BETWEEN_ASKS_FOR_ARRIVING_LETTERS: u64 = 5_000;

static LAST_ASKED_AT_MS: AtomicU64 = AtomicU64::new(0);

pub async fn ask_server_how_many_changes_are_unapplied(router: &RouterHandle) {
    LAST_ASKED_AT_MS.store(js_sys::Date::now() as u64, Ordering::Relaxed);

    let bytes = match router
        .send_request(Request::GetUnappliedLetterTargets, Vec::new())
        .await
    {
        Ok(bytes) => bytes,
        Err(e) => {
            leptos::logging::warn!("GetUnappliedLetterTargets: {e:?}");
            return;
        }
    };

    let reply: Result<GetUnappliedLetterTargetsPayload, ServErr> =
        match Convert::un_payloadify(&bytes) {
            Ok(reply) => reply,
            Err(e) => {
                leptos::logging::warn!("decode unapplied letter targets: {e:?}");
                return;
            }
        };

    match reply {
        Ok(payload) => {
            plexset_unapplied_letter_targets(Some(payload.letters.into_iter().collect()))
        }
        Err(e) => leptos::logging::warn!("server refused unapplied letter targets: {e:?}"),
    }
}

/// For a letter that just arrived. Asks only if we don't know about it
/// and we haven't asked in the last few seconds.
pub async fn ask_if_this_letter_is_news(router: &RouterHandle, letter_id: i64) {
    let since_last_ask =
        (js_sys::Date::now() as u64).saturating_sub(LAST_ASKED_AT_MS.load(Ordering::Relaxed));
    if since_last_ask < MIN_MS_BETWEEN_ASKS_FOR_ARRIVING_LETTERS
        || plexget_letter_is_known_untracked(letter_id)
    {
        return;
    }
    ask_server_how_many_changes_are_unapplied(router).await;
}