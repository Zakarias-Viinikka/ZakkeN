//! Command `[[PageNav|page id]]`: open that page. `rest` is the page id.
use crate::complex_state::navigation_request::plexset_navigation_request;

use super::on_link_click_error::OnLinkClickError;

pub fn run_page_nav(rest: &str) -> Result<(), OnLinkClickError> {
    let page_id = rest.trim();
    if page_id.is_empty() {
        return Err(OnLinkClickError {
            err_msg: "PageNav needs a page id after the |, got nothing".to_string(),
            method: "run_page_nav".to_string(),
            filepath: file!().to_string(),
        });
    }
    plexset_navigation_request(format!("/MainContent/{page_id}"));
    Ok(())
}

const PAGE_NAV_PREFIX: &str = "[[PageNav|";

/// The page ids of every `[[PageNav|id]]` link in `text`, in order, without duplicates.
pub fn page_ids_in_text(text: &str) -> Vec<String> {
    let mut ids: Vec<String> = Vec::new();
    let mut rest = text;
    while let Some(start) = rest.find(PAGE_NAV_PREFIX) {
        let after = &rest[start + PAGE_NAV_PREFIX.len()..];
        let Some(end) = after.find("]]") else {
            break;
        };
        let id = after[..end].trim();
        if id.is_empty() || id.contains('\n') {
            rest = after;
            continue;
        }
        if !ids.iter().any(|existing| existing == id) {
            ids.push(id.to_string());
        }
        rest = &after[end + 2..];
    }
    ids
}
