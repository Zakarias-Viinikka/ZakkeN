//! One sqlite world per run, path from `E2E_DB_PATH` or the default. The
//! server and pytest both read this path from the environment, so a
//! concurrent complete_e2e run can share it if the caller points them at
//! the same file. The default keeps the two suites apart.

pub const DEFAULT_DB_PATH: &str = "/tmp/zakken_e2e_world.sqlite";

pub fn world_db_path() -> String {
    std::env::var("E2E_DB_PATH").unwrap_or_else(|_| DEFAULT_DB_PATH.to_string())
}

pub fn wipe_world_database() -> String {
    let path = world_db_path();
    for suffix in ["", "-wal", "-shm"] {
        let _ = std::fs::remove_file(format!("{path}{suffix}"));
    }
    path
}
