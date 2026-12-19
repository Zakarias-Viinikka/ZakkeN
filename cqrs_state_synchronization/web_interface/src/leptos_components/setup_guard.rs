use leptos::prelude::*;
use leptos_router::hooks::{use_location, use_navigate};

use crate::db::cached_ids;

const SETUP_PATH: &str = "/setup";

/// Redirects to `/setup` when `USER_ID` is missing, unless already there.
#[component]
pub fn SetupGuard() -> impl IntoView {
    let navigate = use_navigate();
    let location = use_location();

    Effect::new(move |_| {
        let path = location.pathname.get();
        if cached_ids::USER_ID.get_untracked().is_none() && path != SETUP_PATH {
            navigate(SETUP_PATH, Default::default());
        }
    });

    ()
}