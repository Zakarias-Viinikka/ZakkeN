//! Listens for `verify_page1` on `window`. Checks whether page 1's yrs
//! doc and its sqlite rows hold the same blocks, and writes the answer
//! to `window.__verify_page1__`:
//!
//!     "true"            they match
//!     "false"           they don't match
//!     "error: <detail>" the check couldn't run
//!
//! From the tester:
//!
//!     window.__verify_page1__ = undefined
//!     window.dispatchEvent(new CustomEvent('verify_page1'))
//!     window.__verify_page1__  // after a tick

#[macro_export]
macro_rules! method_verify_page1 {
    () => {
        let open_for_verify = leptos::prelude::expect_context::<$crate::page_state::OpenPages>();
        let handle = leptos::prelude::window_event_listener_untyped("verify_page1", move |_| {
            leptos::task::spawn_local(async move {
                use leptos::prelude::GetUntracked;
                let window = match web_sys::window() {
                    Some(w) => w,
                    None => return,
                };
                let page_id = open_for_verify.page1.page_id.get_untracked();
                let answer = match $crate::live_verification::compare_sqlite_with_yrs::sqlite_matches_yrs(
                    page_id,
                    &open_for_verify,
                )
                .await
                {
                    Ok(true) => "true".to_string(),
                    Ok(false) => "false".to_string(),
                    Err(e) => format!("error: {e:?}"),
                };
                let _ = js_sys::Reflect::set(
                    &window,
                    &wasm_bindgen::JsValue::from_str("__verify_page1__"),
                    &wasm_bindgen::JsValue::from_str(&answer),
                );
            });
        });
        leptos::prelude::on_cleanup(move || {
            handle.remove();
        });
    };
}
