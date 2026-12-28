//! Yrs docs of pages that aren't open, kept so that every letter doesn't
//! have to build its doc from scratch.
//!
//! A kept doc is only reused while the stored blob is still the one it
//! matches. Anything else that writes the page changes the blob, so no
//! writer has to know about this cache.
//!
//! Call both functions from inside `batcher_handle::run_exclusive`.
use std::collections::VecDeque;
use std::sync::{Arc, Mutex};

use error_stuff::CqrsErr;
use my_yrs_lib::{BossOfYrs, doc_from_snapshot};
use protocol::error::DbError;

use crate::db::cached_ids::try_current_user_id;
use crate::db::reads_wrapper::pages::get_page_blob;

const MAX_BACKGROUND_PAGES: usize = 10;

struct BackgroundPage {
    page_id: String,
    stored_blob: Vec<u8>,
    boss: Arc<BossOfYrs>,
}

struct BackgroundPages {
    // least recently used at the front
    pages: VecDeque<BackgroundPage>,
}

impl BackgroundPages {
    fn take(&mut self, page_id: &str) -> Option<BackgroundPage> {
        let index = self.pages.iter().position(|p| p.page_id == page_id)?;
        self.pages.remove(index)
    }

    fn push(&mut self, page: BackgroundPage) {
        self.take(&page.page_id);
        self.pages.push_back(page);
        while self.pages.len() > MAX_BACKGROUND_PAGES {
            self.pages.pop_front();
        }
    }
}

static BACKGROUND_PAGES: Mutex<BackgroundPages> = Mutex::new(BackgroundPages {
    pages: VecDeque::new(),
});

/// The page's doc, removed from the cache. Hand it back with `keep` once it
/// has been written successfully.
pub async fn take_or_load(page_id: &str) -> Result<Arc<BossOfYrs>, CqrsErr> {
    let stored_now = get_page_blob(page_id.to_string())
        .await
        .map_err(CqrsErr::DbErrorContainer)?;

    // the lock is dropped at the end of this statement, before any await
    let kept = BACKGROUND_PAGES.lock().unwrap().take(page_id);
    if let Some(kept) = kept {
        if kept.stored_blob == stored_now {
            return Ok(kept.boss);
        }
    }

    let user_id = try_current_user_id()?;
    let boss = doc_from_snapshot(stored_now, user_id, page_id.to_string(), crate::get_time())
        .map_err(|e| {
            CqrsErr::DbErrorContainer(DbError::IllegalInput(format!(
                "doc_from_snapshot failed: {e:?}"
            )))
        })?;
    Ok(Arc::new(boss))
}

pub async fn keep(page_id: String, boss: Arc<BossOfYrs>) {
    match get_page_blob(page_id.clone()).await {
        Ok(stored_blob) => BACKGROUND_PAGES.lock().unwrap().push(BackgroundPage {
            page_id,
            stored_blob,
            boss,
        }),
        // not caching only costs a rebuild next time
        Err(e) => leptos::logging::warn!("background_pages: could not keep {page_id}: {e:?}"),
    }
}
