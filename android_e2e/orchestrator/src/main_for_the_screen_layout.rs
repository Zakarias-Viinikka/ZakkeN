//! Puts the emulator window on the left half of the screen and the
//! Chromium window on the right half, so a person watching the run sees
//! both clients at once. Best-effort: a missing window manager command is
//! logged and ignored, because the run's own assertions do not depend on
//! anything being visible.

use std::process::Command;

const SCREEN_WIDTH: u32 = 1920;
const SCREEN_HEIGHT: u32 = 1080;

pub fn put_the_emulator_on_the_left() {
    let half = SCREEN_WIDTH / 2;
    match find_window(&["emulator", "qemu", "Android Emulator"]) {
        Some(id) => {
            resize_window(&id, 0, 0, half, SCREEN_HEIGHT);
            println!("[orchestrator] emulator window placed on the left half");
        }
        None => println!("[orchestrator] no emulator window found to place"),
    }
}


fn find_window(names: &[&str]) -> Option<String> {
    let out = Command::new("wmctrl").arg("-l").output().ok()?;
    let text = String::from_utf8_lossy(&out.stdout);
    for line in text.lines() {
        if names.iter().any(|name| line.contains(name)) {
            return line.split_whitespace().next().map(|s| s.to_string());
        }
    }
    None
}

fn resize_window(id: &str, x: i32, y: i32, width: u32, height: u32) {
    let geometry = format!("0,{x},{y},{width},{height}");
    let _ = Command::new("wmctrl")
        .args(["-i", "-r", id, "-e", &geometry])
        .status();
    let _ = Command::new("wmctrl").args(["-i", "-a", id]).status();
}
