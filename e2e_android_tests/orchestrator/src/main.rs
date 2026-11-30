mod main_for_adb;
mod main_for_building_the_server_binary;
mod main_for_building_the_web_app_build;
mod main_for_cleaning_up_after_the_run;
mod main_for_emulator_preflight;
mod main_for_finding_a_free_port;
mod main_for_installing_the_app;
mod main_for_running_the_tester;
mod main_for_serving_the_web_app_build;
mod main_for_starting_the_server_process;
mod main_for_the_dev_server_tripwire;
mod main_for_the_run_lock;
mod main_for_the_screen_layout;
mod main_for_the_world_database;
mod main_for_wiring_android_adb;

use main_for_building_the_server_binary::main_for_building_the_server_binary;
use main_for_building_the_web_app_build::main_for_building_the_web_app_build;
use main_for_cleaning_up_after_the_run::main_for_cleaning_up_after_the_run;
use main_for_emulator_preflight::main_for_emulator_preflight;
use main_for_finding_a_free_port::main_for_finding_a_free_port;
use main_for_installing_the_app::main_for_installing_the_app;
use main_for_running_the_tester::{TesterInputs, main_for_running_the_tester};
use main_for_serving_the_web_app_build::main_for_serving_the_web_app_build;
use main_for_starting_the_server_process::main_for_starting_the_server_process;
use main_for_the_dev_server_tripwire::main_for_the_dev_server_tripwire;
use main_for_the_run_lock::take;
use main_for_the_world_database::wipe_world_database;
use main_for_wiring_android_adb::{add_reverse_rule, force_stop_the_app};

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let lock = take()?;

    main_for_emulator_preflight().await?;
    main_for_the_dev_server_tripwire()?;

    main_for_building_the_server_binary()?;
    main_for_building_the_web_app_build()?;

    main_for_installing_the_app().await?;

    let db_path = wipe_world_database();
    println!("[orchestrator] world db at {db_path}");

    let server_port = main_for_finding_a_free_port()?;
    let mut server = main_for_starting_the_server_process(server_port, &db_path).await?;
    println!("[orchestrator] server websocket at ws://127.0.0.1:{server_port}/ws");

    add_reverse_rule(server_port).await?;

    let static_port = main_for_finding_a_free_port()?;
    let static_listener = tokio::net::TcpListener::bind(format!("127.0.0.1:{static_port}"))
        .await
        .map_err(|e| format!("could not bind static listener: {e}"))?;
    let static_handle = tokio::spawn(main_for_serving_the_web_app_build(static_listener));

    let web_app_url = format!("http://127.0.0.1:{static_port}/custom_port_setting_page");
    println!("[orchestrator] web app at {web_app_url}");

    let artifacts_dir = default_artifacts_dir();
    std::fs::create_dir_all(&artifacts_dir)
        .map_err(|e| format!("could not create {artifacts_dir}: {e}"))?;
    println!("[orchestrator] artifacts at {artifacts_dir}");

    // Never leave a previous run's app running while we start this one.
    force_stop_the_app().await;

    main_for_the_screen_layout::put_the_emulator_on_the_left();

    let extra_args: Vec<String> = std::env::args().skip(1).collect();
    let exit_code = main_for_running_the_tester(
        TesterInputs {
            web_app_url,
            server_port,
            db_path,
            artifacts_dir,
        },
        extra_args,
    )
    .await?;
    println!("[orchestrator] tester finished with exit code {exit_code}");

    main_for_cleaning_up_after_the_run(server_port).await;

    let _ = server.child.kill().await;
    let _ = server.child.wait().await;
    static_handle.abort();
    lock.release();
    std::process::exit(exit_code);
}

fn default_artifacts_dir() -> String {
    let root = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .map(|p| p.join("artifacts"))
        .unwrap_or_else(|| std::path::PathBuf::from("artifacts"));
    let stamp = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    root.join(format!("android_e2e_{stamp}")).display().to_string()
}
