//! Refuses to run when a dev server is listening on the port the app would
//! dial without the override. The emulator registered a user on the real
//! dev server once already; that must not happen again silently.
//!
//! Both addresses are probed: 127.0.0.1:3000 and whatever
//! `server_url_default` in android_app/local.properties says, when that
//! value parses as host:port.

use std::path::PathBuf;

const DEFAULT_DEV_PORT: u16 = 3000;

pub fn main_for_the_dev_server_tripwire() -> Result<(), String> {
    if std::env::var("E2E_ALLOW_DEV_SERVER").as_deref() == Ok("1") {
        println!("[orchestrator] E2E_ALLOW_DEV_SERVER=1, skipping the dev-server tripwire");
        return Ok(());
    }

    let mut targets: Vec<(String, u16)> = vec![("127.0.0.1".to_string(), DEFAULT_DEV_PORT)];
    if let Some((host, port)) = server_url_default_host_and_port() {
        if !targets.iter().any(|(h, p)| h == &host && *p == port) {
            targets.push((host, port));
        }
    }

    for (host, port) in targets {
        if a_tcp_listener_answers(&host, port) {
            return Err(format!(
                "something is already listening on {host}:{port}, which is where the app dials \
                 without the override. Refusing to run: an Android client left on the wrong \
                 server would pollute it. Stop that server, or pass E2E_ALLOW_DEV_SERVER=1."
            ));
        }
    }
    Ok(())
}

fn a_tcp_listener_answers(host: &str, port: u16) -> bool {
    std::net::TcpStream::connect_timeout(
        &match format!("{host}:{port}").parse() {
            Ok(addr) => addr,
            Err(_) => return false,
        },
        std::time::Duration::from_millis(200),
    )
    .is_ok()
}

/// Reads `server_url_default` out of android_app/local.properties and
/// turns `ws://host:port/ws` into (host, port). Returns None when the key
/// is missing or the value is not a ws:// URL with an explicit port.
fn server_url_default_host_and_port() -> Option<(String, u16)> {
    let path = local_properties_path()?;
    let text = std::fs::read_to_string(path).ok()?;
    for line in text.lines() {
        let line = line.trim();
        if line.starts_with('#') || line.starts_with('!') {
            continue;
        }
        let Some((key, value)) = line.split_once('=') else {
            continue;
        };
        if key.trim() != "server_url_default" {
            continue;
        }
        return parse_ws_url(value.trim());
    }
    None
}

fn parse_ws_url(url: &str) -> Option<(String, u16)> {
    let rest = url.strip_prefix("ws://")?;
    let authority = rest.split('/').next()?;
    let (host, port) = authority.split_once(':')?;
    let port: u16 = port.parse().ok()?;
    Some((host.to_string(), port))
}

fn local_properties_path() -> Option<PathBuf> {
    Some(
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .parent()?
            .parent()?
            .join("android_app/local.properties"),
    )
}
