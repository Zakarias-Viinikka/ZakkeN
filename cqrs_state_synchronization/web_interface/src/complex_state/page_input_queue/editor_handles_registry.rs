//! Complex state: block_id -> EditorHandle, plus the waiters that let the
//! executor ask "give me the handle for block X, or time out".
//!
//! A plain static Mutex, no reactive signal. The registry is read by a task
//! (the executor) that runs outside every component's reactive scope, so a
//! signal here would be owned by whoever created it first, and the executor's
//! read would subscribe to nothing. There is no scope to hang subscriptions on.
//!
//! Who touches it:
//! - `markdown_conversion/markdown_conversion.rs` — registers a handle once its
//!   editor is ready, and unregisters on cleanup with `..._if_still_mine`. The
//!   same block id can re-mount (full_rebuild, page reload), so the token says
//!   "this registration is mine"; a late cleanup of a stale mount cannot remove
//!   the newer registration for the same block id.
//! - `page_input_executor/*` — the executor. It reads by block id
//!   (`plexget_editor_handle`), reads by the physical editor id an item carries
//!   (`plexget_editor_handle_by_editor_id`), and blocks with a timeout on
//!   `wait_for_editor_handle(block_id, timeout)` when the target block's editor
//!   hasn't mounted yet.
//!
//! `wait_for_editor_handle` fires on register. There is no polling.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, LazyLock, Mutex};
use std::time::Duration;

use futures_channel::oneshot;
use futures_util::future::{Either, select};
use gloo_timers::future::TimeoutFuture;

use super::editor_handle::EditorHandle;

pub type EditorHandleToken = u64;

struct Entry {
    token: EditorHandleToken,
    handle: Arc<EditorHandle>,
}

#[derive(Default)]
struct Registry {
    by_block: HashMap<String, Entry>,
    waiters_by_block: HashMap<String, Vec<oneshot::Sender<()>>>,
}

static REGISTRY: LazyLock<Mutex<Registry>> = LazyLock::new(|| Mutex::new(Registry::default()));

static NEXT_TOKEN: AtomicU64 = AtomicU64::new(1);

/// Registers (or replaces) the handle for `block_id`. Returns the token that
/// identifies this registration.
pub fn plexset_register_editor_handle(
    block_id: String,
    handle: Arc<EditorHandle>,
) -> EditorHandleToken {
    let token = NEXT_TOKEN.fetch_add(1, Ordering::Relaxed);
    let waiters = {
        let mut reg = match REGISTRY.lock() {
            Ok(g) => g,
            Err(e) => {
                leptos::logging::error!(
                    "err_msg=registry lock poisoned: {e}, \
                     method=plexset_register_editor_handle, \
                     file=complex_state/page_input_queue/editor_handles_registry.rs"
                );
                return token;
            }
        };
        reg.by_block
            .insert(block_id.clone(), Entry { token, handle });
        reg.waiters_by_block.remove(&block_id).unwrap_or_default()
    };
    for w in waiters {
        let _ = w.send(());
    }
    token
}

/// Removes the entry only if it is still the one `token` registered.
pub fn plexset_unregister_editor_handle_if_still_mine(block_id: &str, token: EditorHandleToken) {
    let mut reg = match REGISTRY.lock() {
        Ok(g) => g,
        Err(e) => {
            leptos::logging::error!(
                "err_msg=registry lock poisoned: {e}, \
                 method=plexset_unregister_editor_handle_if_still_mine, \
                 file=complex_state/page_input_queue/editor_handles_registry.rs"
            );
            return;
        }
    };
    let is_still_mine = reg.by_block.get(block_id).map(|e| e.token) == Some(token);
    if is_still_mine {
        reg.by_block.remove(block_id);
    }
}

pub fn plexget_editor_handle(block_id: &str) -> Option<Arc<EditorHandle>> {
    match REGISTRY.lock() {
        Ok(reg) => reg.by_block.get(block_id).map(|e| e.handle.clone()),
        Err(e) => {
            leptos::logging::error!(
                "err_msg=registry lock poisoned: {e}, \
                 method=plexget_editor_handle, \
                 file=complex_state/page_input_queue/editor_handles_registry.rs"
            );
            None
        }
    }
}

pub fn plexget_editor_handle_by_editor_id(editor_id: &str) -> Option<Arc<EditorHandle>> {
    match REGISTRY.lock() {
        Ok(reg) => reg
            .by_block
            .values()
            .find(|e| e.handle.editor_id == editor_id)
            .map(|e| e.handle.clone()),
        Err(e) => {
            leptos::logging::error!(
                "err_msg=registry lock poisoned: {e}, \
                 method=plexget_editor_handle_by_editor_id, \
                 file=complex_state/page_input_queue/editor_handles_registry.rs"
            );
            None
        }
    }
}

/// Waits for a registration for `block_id`, up to `timeout`. Fires on register.
/// Returns None on timeout (the caller treats that as "the block is gone").
pub async fn wait_for_editor_handle(
    block_id: &str,
    timeout: Duration,
) -> Option<Arc<EditorHandle>> {
    if let Some(handle) = plexget_editor_handle(block_id) {
        return Some(handle);
    }

    let (tx, rx) = oneshot::channel();
    {
        let mut reg = match REGISTRY.lock() {
            Ok(g) => g,
            Err(e) => {
                leptos::logging::error!(
                    "err_msg=registry lock poisoned: {e}, \
                     method=wait_for_editor_handle, \
                     file=complex_state/page_input_queue/editor_handles_registry.rs"
                );
                return None;
            }
        };
        if reg.by_block.contains_key(block_id) {
            let handle = reg.by_block.get(block_id).map(|e| e.handle.clone());
            drop(reg);
            return handle;
        }
        reg.waiters_by_block
            .entry(block_id.to_string())
            .or_default()
            .push(tx);
    }

    let timer = TimeoutFuture::new(timeout.as_millis() as u32);
    match select(rx, timer).await {
        Either::Left((Ok(()), _)) => plexget_editor_handle(block_id),
        Either::Left((Err(_), _)) => None,
        Either::Right(_) => None,
    }
}
