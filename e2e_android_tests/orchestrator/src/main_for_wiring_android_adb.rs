//! Sets up and tears down the two adb bits the suite needs for its whole
//! length: `reverse tcp:<port> tcp:<port>` so the app's
//! `ws://127.0.0.1:<port>/ws` reaches the PC's server, and a force-stop so
//! the next run starts from a cold process.
//!
//! The override file is written per test by the tester, because `pm clear`
//! removes it. Only its cleanup happens here.

use crate::main_for_adb::{adb_stdout, shell};

const PACKAGE: &str = "z.zndroid";
const OVERRIDE_PATH: &str = "files/server_url_override";

pub async fn add_reverse_rule(server_port: u16) -> Result<(), String> {
    let spec = format!("tcp:{server_port}");
    adb_stdout(&["reverse", &spec, &spec]).await.map(|_| ())
}

pub async fn remove_reverse_rule(server_port: u16) {
    let spec = format!("tcp:{server_port}");
    let _ = adb_stdout(&["reverse", "--remove", &spec]).await;
}

pub async fn remove_the_override_file() {
    let _ = shell(&format!("run-as {PACKAGE} rm -f {OVERRIDE_PATH}")).await;
}

pub async fn force_stop_the_app() {
    let _ = shell(&format!("am force-stop {PACKAGE}")).await;
}
