//! Runs pytest in `tester/` against the currently running web app, the
//! server and the emulator. Returns pytest's exit code so the orchestrator
//! can exit with it.
//!
//! Every value the tester needs arrives as an environment variable, so
//! nothing in the tester reads the process argv for configuration.

use std::path::PathBuf;

pub struct TesterInputs {
    pub web_app_url: String,
    pub server_port: u16,
    pub db_path: String,
    pub artifacts_dir: String,
}

pub async fn main_for_running_the_tester(
    inputs: TesterInputs,
    extra_args: Vec<String>,
) -> Result<i32, String> {
    let workspace = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .ok_or("orchestrator crate has no parent folder")?
        .to_path_buf();
    let tester = workspace.join("tester");

    let mut command = tokio::process::Command::new("python3");
    command
        .args(["-m", "pytest", "-v"])
        .args(&extra_args)
        .current_dir(&tester)
        .env("WEB_APP_URL", &inputs.web_app_url)
        .env("SERVER_PORT", inputs.server_port.to_string())
        .env("E2E_DB_PATH", &inputs.db_path)
        .env("E2E_ARTIFACTS_DIR", &inputs.artifacts_dir);

    if std::env::var("HEADLESS").is_ok() {
        command.env("HEADLESS", std::env::var("HEADLESS").unwrap_or_default());
    }

    let status = command
        .status()
        .await
        .map_err(|e| format!("could not run pytest: {e}"))?;

    Ok(status.code().unwrap_or(-1))
}
