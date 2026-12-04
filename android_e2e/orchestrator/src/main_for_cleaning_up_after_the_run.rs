//! Runs no matter how pytest exited. Every step tolerates failure: a
//! cleanup that errors should not hide pytest's report.

use crate::main_for_wiring_android_adb::{
    force_stop_the_app, remove_reverse_rule, remove_the_override_file,
};

pub async fn main_for_cleaning_up_after_the_run(server_port: u16) {
    remove_the_override_file().await;
    remove_reverse_rule(server_port).await;
    force_stop_the_app().await;
    println!("[orchestrator] removed override, reverse rule and force-stopped the app");
}
