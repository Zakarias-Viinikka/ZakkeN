//! The only place in the orchestrator that spawns `adb`.
//!
//! Every call carries `-s emulator-5554`. The serial is a constant, never
//! read from the environment, and callers cannot pass their own `-s`
//! because the subcommand is checked against a whitelist first and the
//! rest of the argv is handed over as-is.

use std::process::Output;

pub const EMULATOR_SERIAL: &str = "emulator-5554";

/// Subcommands the orchestrator is allowed to run. Anything else is a bug.
const ALLOWED_SUBCOMMANDS: &[&str] = &["get-state", "shell", "exec-out", "reverse"];

pub async fn adb(args: &[&str]) -> Result<Output, String> {
    let Some(subcommand) = args.first() else {
        return Err("adb called with no subcommand".to_string());
    };
    if subcommand.starts_with('-') {
        return Err(format!(
            "adb subcommand must not be a flag: '{subcommand}'. The serial is fixed in main_for_adb.rs."
        ));
    }
    if !ALLOWED_SUBCOMMANDS.contains(subcommand) {
        return Err(format!(
            "adb subcommand '{subcommand}' is not whitelisted in main_for_adb.rs"
        ));
    }

    let mut command = tokio::process::Command::new("adb");
    command.arg("-s").arg(EMULATOR_SERIAL);
    command.args(args);
    command
        .output()
        .await
        .map_err(|e| format!("could not run adb {args:?}: {e}"))
}

/// Run adb and return trimmed stdout. A non-zero exit is an error that
/// carries stderr, so a failing call names itself in the report.
pub async fn adb_stdout(args: &[&str]) -> Result<String, String> {
    let out = adb(args).await?;
    if !out.status.success() {
        return Err(format!(
            "adb {args:?} exited with {}: {}",
            out.status,
            String::from_utf8_lossy(&out.stderr).trim()
        ));
    }
    Ok(String::from_utf8_lossy(&out.stdout).trim().to_string())
}

/// The one device command helper the orchestrator needs: a single string
/// handed to `sh -c` on the device.
pub async fn shell(command: &str) -> Result<String, String> {
    adb_stdout(&["shell", command]).await
}
