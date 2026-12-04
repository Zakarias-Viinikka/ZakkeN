//! Spawns the real zakken_server binary on the requested port with the
//! world db, and waits until the port accepts TCP before returning.
//!
//! Assumes the binary name is `zakken_server` and the build package is
//! `server_core`. If that changes, this file and
//! main_for_building_the_server_binary need updating together.

use crate::main_for_building_the_server_binary::zakken_server_folder;
use std::path::PathBuf;
use std::time::Duration;

pub struct ServerProcess {
    pub child: tokio::process::Child,
}

pub async fn main_for_starting_the_server_process(
    port: u16,
    db_path: &str,
) -> Result<ServerProcess, String> {
    let server_binary = server_binary_path()?;

    let child = tokio::process::Command::new(&server_binary)
        .arg("zzport")
        .arg(port.to_string())
        .arg("zzpath")
        .arg(db_path)
        .stdout(std::process::Stdio::inherit())
        .stderr(std::process::Stdio::inherit())
        .kill_on_drop(true)
        .spawn()
        .map_err(|e| format!("could not spawn {}: {e}", server_binary.display()))?;

    wait_until_port_answers(port, Duration::from_secs(10)).await?;
    Ok(ServerProcess { child })
}

fn server_binary_path() -> Result<PathBuf, String> {
    Ok(zakken_server_folder()?.join("target/debug/zakken_server"))
}

async fn wait_until_port_answers(port: u16, timeout: Duration) -> Result<(), String> {
    let deadline = std::time::Instant::now() + timeout;
    loop {
        if tokio::net::TcpStream::connect(("127.0.0.1", port))
            .await
            .is_ok()
        {
            return Ok(());
        }
        if std::time::Instant::now() >= deadline {
            return Err(format!(
                "server did not answer on 127.0.0.1:{port} within {timeout:?}"
            ));
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
}
