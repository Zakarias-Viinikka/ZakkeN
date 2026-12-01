# Build and environment

Written 2026-11-29, updated 2026-12-01 (the CM6 bundle is now copied by
`android_app/update.sh`, and the live Android e2e suite is the
cross-client one). Some of this changes with the machine, so recheck
before trusting the surprising parts.

## Nothing at the root is a workspace

Each folder is its own Cargo workspace. They are tied together by
absolute path dependencies in Cargo.toml (cqrs, yrs, love_letter,
zakken_server and web_diff_viewer all point at absolute paths into
ZakkeN and ~/ProgStuff/z_db). Moving or renaming a folder breaks them,
and nothing checks it until a build fails.

## local_cargo.sh

A per-directory wrapper around cargo that sets RUSTFLAGS for mold and
then forwards. Each package that needs a default binary puts one at its
own root: zakken_server/local_cargo.sh runs zakken_server, and c t there
runs cargo test --workspace. A lookup walks up from the current
directory, so a directory with no local_cargo.sh of its own finds the
nearest one above it.

cqrs's local_cargo.sh makes c c run --workspace --exclude web_interface;
web_interface still checks on trunk save.

## The z_db web build is a committed artifact

The web build of z_db is wasm built with wasm-pack and copied into
cqrs/web_interface/zdb_web_output by
update_hard_copied_z_db_web_output.sh. The copy overwrites
worker_wrapper.js, which holds a hardcoded connection name, and that
name must be changed back to cqrs after every copy. Two projects sharing
a name share the same OPFS database.

The same applies to update.sh for Android: it copies .so files,
generated UniFFI Kotlin, and the built CM6 bundle
(`markdown_web_output/cm_bridge.js`) into android_app, and recreates the
Kotlin folders each run. Never hand-edit the generated Kotlin, and never
hand-edit the copy of `cm_bridge.js` under
`android_app/app/src/main/assets/`; edit `markdown_js/src/`, run
`rebuild_markdown.sh`, then `update.sh`.

## Known cargo annoyances

Cargo prints "skipping duplicate package" on every invocation because
ZakkeN is itself a clone of the GitHub repo, so cargo sees the same git
URL at a local path and in its checkout cache. Cosmetic.

Cargo needs the package name on the left of a dependency line, not the
lib name. yrs's package name is yrs but its lib name is my_yrs_lib, so
Cargo.toml says yrs.path and the code says use my_yrs_lib. Reversing
them gives "no matching package named my_yrs_lib".

A workspace crate cannot share a name with a path or git dependency.
zakken_server's db crate was renamed db_core for exactly this reason,
because z_db also has a crate named db.

Two different crates are named error_stuff, cqrs's and the server's.
They are separate workspaces so it resolves, but the name is ambiguous
in conversation.

nightly rustc hashes change daily. Every workspace with a target dir
built on an old hash fails every dependency with "found crate X
compiled by an incompatible version of rustc". cargo clean in each, then
rebuild. This is the most common way a morning starts badly.

## Running things

Web client: trunk serve from
cqrs_state_synchronization/web_interface. The markdown JS has to be
rebuilt with ./rebuild_markdown.sh after any change under markdown_js/,
or nothing changes. Then run `android_app/update.sh` so Android's copy of
the bundle is current too; otherwise the two clients run different
editor code.

Server: zakken_server, listening on /ws on port 3000. For Android
development, adb reverse tcp:3000 tcp:3000 then the default
ws://127.0.0.1:3000/ws works.

diff viewer: c r at the web_diff_viewer workspace root serves the demo;
c t runs the native tests.

Android: build_and_install.sh for a device, or install_on_emulator.sh
for the emulator. The live e2e suite is `cd ../e2e_android_tests &&
./local_cargo.sh run` (a Rust orchestrator starts the real server and
serves the web app); `run-ui-tests.sh` only runs the old Appium suite
under `manual_tests/`.

complete_e2e: needs a built web app and a server; the Rust orchestrator
spawns pytest. Its web-app build check is content-based (a hash marker
at dist/.source_fingerprint) rather than mtime-based, because mtime
missed real changes and silently served stale wasm. The hash covers
web_interface/src, web_interface/css, the two trunk copy-dir asset
folders (markdown_web_output and zdb_web_output), the workspace
Cargo.lock one level up, the build config files at the top of
web_interface, and every path-dependency's src/, Cargo.toml and
build.rs, walked transitively from web_interface/Cargo.toml. Without
that walk, an edit inside a path dep (yrs, text_diff, the viewer, the
planner) leaves the marker "fresh" and the old wasm keeps being served.
That is what `rm -rf dist` was once the workaround for.

The hash is taken before trunk runs and written on success, not
recomputed afterwards. Recomputing afterwards recorded a file edited
during the build as already built, so the next run served wasm that
never contained it.

The same file exists in e2e_android_tests/orchestrator and had drifted
much further: no path-dep walk, no asset folders, no lockfile, so
editing a path dep there never rebuilt. The two are now identical
except for the module doc. Keep them in step.

## RUSTFLAGS and wasm

`RUSTFLAGS` exported in the shell overrides `[target.*.rustflags]` in
`~/.cargo/config.toml` for every target, not only the one the config
scopes it to. If the config sets mold on x86_64 but
`RUSTFLAGS=-C link-arg=-fuse-ld=mold` is exported globally, wasm builds
fail at link time with:

    rust-lld: error: unknown argument: -fuse-ld=mold

`trunk build` fails the same way. Fix: run the build with

    env -u RUSTFLAGS cargo build ...

(or `env -u RUSTFLAGS ./local_cargo.sh r ...`) rather than exporting
the flag globally. The alternative is
`CARGO_TARGET_WASM32_UNKNOWN_UNKNOWN_RUSTFLAGS`, which applies only to
wasm. Once you have run the e2e orchestrator with `env -u RUSTFLAGS`
once, doing it every time becomes reflex; it is the cheapest thing to
try first when a wasm or trunk build fails on a line about
`-fuse-ld=mold`.

## Two trunks, one dist

`trunk build` and `trunk serve` writing into the same `dist/` race. One
clears or moves the stage directory while the other is writing into it,
and `trunk build` fails with:

    error writing finalized HTML output
    ...
    error writing JS loader file to stage dir: No such file or directory

The e2e orchestrator runs its own `trunk build` in web_interface, so it
will hit this on every run if you have a `trunk serve` open in another
terminal on the same `web_interface`. The symptom is a one-off "trunk
build failed: exit status: 1" from the orchestrator, gone on retry, gone
entirely once the other process exits. Stop one before the other.

## Things that no longer exist

coding_style.md was missing from disk for a while, although fifteen
references across the repo pointed at it. It is now at
docs/coding_style.md, restored from git and pasted in from the human's
own prompt storage, which is where the canonical copy lives. Treat that
copy as possibly stale.
