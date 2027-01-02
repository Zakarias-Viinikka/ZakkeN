use leptos::prelude::*;

use crate::complex_state::unapplied_letters::plexget_unapplied_letter_targets;
use crate::page_state::OpenPages;

/// Shows how many changes from the server aren't applied here yet, in
/// total and for each open page. Hidden until the server has answered.
#[component]
pub fn BackgroundActivityIndicator() -> impl IntoView {
    let open = expect_context::<OpenPages>();

    let text = move || -> Option<String> {
        let targets = plexget_unapplied_letter_targets()?;
        let count_for = |page_id: &str| targets.values().filter(|t| t.as_str() == page_id).count();
        let left = open.page1.page_id.get();
        let right = open.page2.page_id.get();

        let mut text = format!("Unapplied Changes: {}", targets.len());
        if !left.is_empty() {
            let name = if right.is_empty() { "This page" } else { "Left page" };
            text.push_str(&format!(" · {name}: {}", count_for(&left)));
        }
        if !right.is_empty() {
            text.push_str(&format!(" · Right page: {}", count_for(&right)));
        }
        Some(text)
    };

    view! {
        <div class="background-activity-indicator" hidden=move || text().is_none()>
            {text}
        </div>
    }
}