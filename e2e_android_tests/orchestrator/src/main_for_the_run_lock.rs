//! One emulator means one run at a time. The lock file holds the pid of
//! the run that owns it, so a stale file left by a killed process can be
//! detected through /proc instead of blocking every later run.

use std::io::Write;
use std::path::Path;

const LOCK_PATH: &str = "/tmp/zakken_e2e_android.lock";

pub struct RunLock {
    path: String,
}

pub fn take() -> Result<RunLock, String> {
    if Path::new(LOCK_PATH).exists() {
        let holder = std::fs::read_to_string(LOCK_PATH).unwrap_or_default();
        let pid = holder.trim().to_string();
        let alive = pid.parse::<u32>().is_ok_and(|p| Path::new(&format!("/proc/{p}")).exists());
        if alive {
            return Err(format!(
                "another android e2e run holds {LOCK_PATH} (pid {pid}). One emulator, one run."
            ));
        }
        println!("[orchestrator] removing stale lock {LOCK_PATH} (pid {pid} is gone)");
        let _ = std::fs::remove_file(LOCK_PATH);
    }

    let mut file = std::fs::File::create(LOCK_PATH)
        .map_err(|e| format!("could not create {LOCK_PATH}: {e}"))?;
    writeln!(file, "{}", std::process::id())
        .map_err(|e| format!("could not write {LOCK_PATH}: {e}"))?;

    Ok(RunLock {
        path: LOCK_PATH.to_string(),
    })
}

impl RunLock {
    pub fn release(&self) {
        let _ = std::fs::remove_file(&self.path);
    }
}

impl Drop for RunLock {
    fn drop(&mut self) {
        self.release();
    }
}
