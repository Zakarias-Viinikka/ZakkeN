//! Builds and installs the debug APK on the emulator, then proves the app
//! is installed and debuggable by running `run-as z.zndroid true`. Without
//! that, every write the harness does into `files/` would fail later with
//! a confusing error.

use std::path::PathBuf;

use crate::main_for_adb::adb_stdout;

const PACKAGE: &str = "z.zndroid";

pub async fn main_for_installing_the_app() -> Result<(), String> {
    if std::env::var("E2E_SKIP_ANDROID_INSTALL").as_deref() == Ok("1") {
        println!("[orchestrator] E2E_SKIP_ANDROID_INSTALL=1, not rebuilding the app");
    } else {
        let android_app = android_app_folder()?;
        let script = android_app.join("install_on_emulator.sh");
        if !script.exists() {
            return Err(format!("{} does not exist", script.display()));
        }
        let status = std::process::Command::new("bash")
            .arg(&script)
            .current_dir(&android_app)
            .status()
            .map_err(|e| format!("could not run install_on_emulator.sh: {e}"))?;
        if !status.success() {
            return Err(format!(
                "install_on_emulator.sh failed ({status}). The app will not be installed for this run."
            ));
        }
    }

    adb_stdout(&["shell", &format!("run-as {PACKAGE} true")])
        .await
        .map_err(|e| {
            format!(
                "`run-as {PACKAGE} true` failed, so the installed app is not debuggable or is \
                 missing: {e}"
            )
        })?;
    println!("[orchestrator] app {PACKAGE} installed and debuggable");
    Ok(())
}

fn android_app_folder() -> Result<PathBuf, String> {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .and_then(|p| p.parent())
        .map(|p| p.join("android_app"))
        .ok_or_else(|| "orchestrator crate has no grandparent folder".to_string())
}
