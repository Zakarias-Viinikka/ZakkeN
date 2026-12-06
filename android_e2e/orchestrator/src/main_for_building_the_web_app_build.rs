//! Runs `trunk build` in web_interface when the sources have changed.
//!
//! Freshness is content-based, not mtime-based. mtime comparison was
//! missing changes: coarse timestamps, atomic writes and a second
//! `trunk serve` touching dist can all leave dist newer than a source
//! that has actually changed.
//!
//! A marker file `web_interface/dist/.source_fingerprint` stores a hash
//! of every tracked input, taken before trunk runs. Next run recomputes
//! the hash and compares. Different → rebuild. Same → skip. No marker →
//! rebuild. Taking it before the build is what makes a file edited
//! mid-build cause a rebuild next run instead of being recorded as
//! already built.
//!
//! Tracked inputs include every path-dependency's source, walked
//! transitively from `web_interface/Cargo.toml`, plus the trunk
//! `copy-dir` assets named in index.html. Before 2026-11-30 the walk
//! stopped at `web_interface/src`, so editing a path-dep (yrs,
//! text_diff, the viewer, the planner) left the marker "fresh" and the
//! old wasm kept being served. Symptom: an app fix "didn't take effect"
//! until `rm -rf dist`, or a test that failed on a bug already fixed
//! in source. If you add a new path dep, no action needed — the walker
//! picks it up from Cargo.toml. If you add one through
//! `[workspace.dependencies]` / `{ workspace = true }` inheritance, the
//! walker will miss it; add that folder here by hand in that case.
//!
//! This file is duplicated in complete_e2e/orchestrator and
//! e2e_android_tests/orchestrator. Keep the two in step.

use std::collections::HashSet;
use std::path::{Path, PathBuf};

pub fn main_for_building_the_web_app_build() -> Result<(), String> {
    let web_app = web_interface_folder()?;

    // Hashed before the build runs, not after. A tracked file edited while
    // trunk is compiling is not in the wasm that build produced, so the
    // marker must not claim it is. Hashing first leaves the next run
    // comparing a different value and rebuilding, which is the direction
    // to be wrong in.
    let fingerprint = source_fingerprint(&web_app)?;
    if the_existing_build_is_still_fresh(&web_app, &fingerprint)? {
        println!("[orchestrator] web_interface build is up to date");
        return Ok(());
    }

    let status = std::process::Command::new("trunk")
        .arg("build")
        .env_remove("RUSTFLAGS")
        .current_dir(&web_app)
        .status()
        .map_err(|e| format!("could not run trunk: {e}"))?;
    if !status.success() {
        return Err(format!("trunk build failed: {status}"));
    }
    write_marker(&web_app, fingerprint)?;
    Ok(())
}

pub fn web_interface_folder() -> Result<PathBuf, String> {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .and_then(|p| p.parent())
        .map(|p| p.join("cqrs_state_synchronization/web_interface"))
        .ok_or_else(|| "orchestrator crate has no grandparent folder".to_string())
}

fn the_existing_build_is_still_fresh(web_app: &Path, current: &str) -> Result<bool, String> {
    if !web_app.join("dist/index.html").exists() {
        return Ok(false);
    }
    let marker = web_app.join("dist/.source_fingerprint");
    let stored = std::fs::read_to_string(&marker)
        .ok()
        .map(|s| s.trim().to_string());
    Ok(stored.as_deref() == Some(current))
}

fn write_marker(web_app: &Path, fingerprint: String) -> Result<(), String> {
    let marker = web_app.join("dist/.source_fingerprint");
    std::fs::write(&marker, fingerprint).map_err(|e| format!("could not write marker: {e}"))
}

fn source_fingerprint(web_app: &Path) -> Result<String, String> {
    let mut paths = tracked_inputs(web_app);
    paths.sort();
    paths.dedup();
    let mut total: u64 = 0;
    for path in paths {
        if let Ok(bytes) = std::fs::read(&path) {
            for &b in &bytes {
                total = total.wrapping_mul(31).wrapping_add(b as u64);
            }
        }
    }
    Ok(format!("{:x}", total))
}

fn tracked_inputs(web_app: &Path) -> Vec<PathBuf> {
    let mut paths = vec![
        web_app.join("index.html"),
        web_app.join("Cargo.toml"),
        web_app.join("Trunk.toml"),
        web_app.join("trunk.toml"),
        web_app.join("rust-toolchain.toml"),
        // The workspace lockfile sits one level up, outside web_app.
        web_app.join("../Cargo.lock"),
    ];
    // `markdown_web_output` and `zdb_web_output` are trunk `copy-dir` assets
    // named in index.html. Both are produced outside cargo — by
    // rebuild_markdown.sh and the z_db copy script — and live outside `src`,
    // so a rebuilt bridge would otherwise leave the marker fresh while dist
    // kept serving the copy trunk made last time.
    for folder in ["src", "css", "markdown_web_output", "zdb_web_output"] {
        collect_files_recursive(&web_app.join(folder), &mut paths);
    }
    let mut visited: HashSet<PathBuf> = HashSet::new();
    collect_path_dependency_trees(web_app, &mut paths, &mut visited);
    paths
}

/// Recurse through `crate_dir`'s path dependencies, collecting each dep's
/// `src/` folder, its `Cargo.toml` and its `build.rs` if it has one.
/// Cycle-safe via `visited`.
fn collect_path_dependency_trees(
    crate_dir: &Path,
    out: &mut Vec<PathBuf>,
    visited: &mut HashSet<PathBuf>,
) {
    let Ok(canonical) = crate_dir.canonicalize() else {
        return;
    };
    if !visited.insert(canonical) {
        return;
    }
    let Ok(manifest) = std::fs::read_to_string(crate_dir.join("Cargo.toml")) else {
        return;
    };
    for dep_path in path_dependencies_in(&manifest) {
        let resolved = if Path::new(&dep_path).is_absolute() {
            PathBuf::from(&dep_path)
        } else {
            crate_dir.join(&dep_path)
        };
        collect_files_recursive(&resolved.join("src"), out);
        let dep_manifest = resolved.join("Cargo.toml");
        if dep_manifest.exists() {
            out.push(dep_manifest);
        }
        let build_rs = resolved.join("build.rs");
        if build_rs.exists() {
            out.push(build_rs);
        }
        collect_path_dependency_trees(&resolved, out, visited);
    }
}

fn path_dependencies_in(manifest: &str) -> Vec<String> {
    let mut out = Vec::new();
    for line in manifest.lines() {
        if let Some(p) = extract_path_value(line) {
            out.push(p);
        }
    }
    out.sort();
    out.dedup();
    out
}

/// Pull a path string out of one line of a `Cargo.toml`. Accepts the three
/// shapes path dependencies take:
///
///     dep = { path = "../dep" }
///     dep.path = "../dep"
///     path = "../dep"        (inside [dependencies] etc.)
///
/// Rejects `[lib] path = "src/lib.rs"` and `[[bin]] path = "..."` by
/// requiring the value to look like a path rather than a source file
/// inside this crate: absolute, `./`, or `../`.
///
/// Three failure modes, all toward stale rather than a spurious rebuild:
/// a bare relative dep path (`path = "crates/foo"`, which is legal cargo)
/// is dropped silently; a `{ workspace = true }` dependency is missed
/// because the path is not on the line at all; and `path = "foo"` is
/// dropped for the same reason as the first. Edits inside such a dep
/// leave the marker fresh. Reading the manifest table by table would
/// close all three; the line scan above does not.
fn extract_path_value(line: &str) -> Option<String> {
    let trimmed = line.trim();
    if trimmed.is_empty() || trimmed.starts_with('#') {
        return None;
    }
    let needle = "path";
    let mut rest = trimmed;
    while let Some(idx) = rest.find(needle) {
        let before_ok = idx == 0
            || !(rest.as_bytes()[idx - 1].is_ascii_alphanumeric()
                || rest.as_bytes()[idx - 1] == b'_');
        let after = &rest[idx + needle.len()..];
        let after_ok = after
            .chars()
            .next()
            .map(|c| !c.is_alphanumeric() && c != '_')
            .unwrap_or(false);
        if before_ok && after_ok {
            let after_trim = after.trim_start();
            if let Some(eq_rest) = after_trim.strip_prefix('=') {
                let value_part = eq_rest.trim_start();
                if let Some(quote) = value_part.chars().next() {
                    if quote == '"' || quote == '\'' {
                        let body = &value_part[1..];
                        if let Some(end) = body.find(quote) {
                            let value = &body[..end];
                            if value.starts_with('/')
                                || value.starts_with("./")
                                || value.starts_with("../")
                            {
                                return Some(value.to_string());
                            }
                        }
                    }
                }
            }
        }
        rest = &rest[idx + needle.len()..];
    }
    None
}

fn collect_files_recursive(folder: &Path, out: &mut Vec<PathBuf>) {
    let Ok(entries) = std::fs::read_dir(folder) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_dir() {
            collect_files_recursive(&path, out);
        } else {
            out.push(path);
        }
    }
}