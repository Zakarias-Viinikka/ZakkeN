use std::sync::atomic::{AtomicU16, Ordering};

use error_stuff::CqrsErr;
use protocol::error::DbError;

use crate::db::key_value_storage_db_actions::{read_key_value_from_db, write_key_value_to_db};

const KEY: &str = "server_port";
pub const DEFAULT_PORT: u16 = 3000;

/// In-memory copy of the `server_port` row, so the connect code can read
/// it without awaiting the db. `load_port_from_db` fills it during init.
static PORT: AtomicU16 = AtomicU16::new(DEFAULT_PORT);

pub fn get_port() -> u16 {
    PORT.load(Ordering::SeqCst)
}

/// Reads the `server_port` row into the cache. A missing row is created
/// with `DEFAULT_PORT`, so the row always exists and can be edited by hand.
pub async fn load_port_from_db() -> Result<(), CqrsErr> {
    match read_key_value_from_db(KEY).await? {
        Some(s) => {
            let port = s.parse::<u16>().map_err(|e| {
                CqrsErr::DbErrorContainer(DbError::IllegalInput(format!(
                    "key_value_storage {KEY} is {s:?}, not a port number: {e}"
                )))
            })?;
            PORT.store(port, Ordering::SeqCst);
            Ok(())
        }
        None => set_port(DEFAULT_PORT).await,
    }
}

/// Updates the cache first, then saves the row. The cache is set before the
/// first await on purpose: the tester fires this and registers right after,
/// and the connect code must see the new port even if the db write is
/// still in flight.
pub async fn set_port(n: u16) -> Result<(), CqrsErr> {
    PORT.store(n, Ordering::SeqCst);
    write_key_value_to_db(KEY, &n.to_string()).await
}