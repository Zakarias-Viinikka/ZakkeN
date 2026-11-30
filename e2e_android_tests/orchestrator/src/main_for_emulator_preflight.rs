//! Checks the emulator is up and is the x86_64 image the app's libs are
//! built for. Runs before any build, so a missing emulator fails in
//! seconds instead of after a gradle run.

use crate::main_for_adb::{adb_stdout, shell};

const BOOT_COMMAND: &str = r#"(/home/zakke/Android/Sdk/emulator/emulator -avd e2e_x86 -port 5554 -no-snapshot -gpu host > "$HOME/.android/e2e_x86.log" 2>&1 </dev/null &) && adb -s emulator-5554 wait-for-device && until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done && adb -s emulator-5554 shell wm size 720x1600 && adb -s emulator-5554 shell wm density 280"#;

pub async fn main_for_emulator_preflight() -> Result<(), String> {
    let state = adb_stdout(&["get-state"]).await.unwrap_or_default();
    if state != "device" {
        return Err(format!(
            "emulator is not in state 'device' (got '{state}'). Boot it with:\n\n{BOOT_COMMAND}\n"
        ));
    }

    let booted = shell("getprop sys.boot_completed").await.unwrap_or_default();
    if booted != "1" {
        return Err(format!(
            "emulator has not finished booting (sys.boot_completed='{booted}'). Wait, or boot it with:\n\n{BOOT_COMMAND}\n"
        ));
    }

    let abi = shell("getprop ro.product.cpu.abi").await.unwrap_or_default();
    if abi != "x86_64" {
        return Err(format!(
            "emulator ABI is '{abi}', expected x86_64. The app's x86_64 libs only load there."
        ));
    }

    println!("[orchestrator] emulator emulator-5554 ready (x86_64, booted)");
    Ok(())
}
