use leptos::prelude::*;
use server_protocol::ExportZip;
use shared_internals::ClientCommand;

use crate::complex_state::router_handle;
use crate::owner_of_interacting_with_server::ConnState;
use crate::leptos_components::small_components::popup::show_popup;
use crate::owner_of_interacting_with_server::import_requests::fetch_export_zips;
use crate::owner_of_interacting_with_server::main_for_importing_pages_from_export_zip::import_pages_from_export_zip;

#[derive(Clone, Copy, PartialEq, Eq)]
enum Busy {
    Idle,
    Exporting,
    Importing,
}

#[component]
pub fn ImpOrExport() -> impl IntoView {
    // The zips live on the server's disk. The browser can't list that
    // folder, so the server names the files and the client only ever sends
    // back one of the paths it was handed.
    // None until the server has answered, so "No exports yet" is only
    // shown when that is known.
    let (zips, set_zips) = signal(None::<Vec<ExportZip>>);
    let (chosen_path, set_chosen_path) = signal(String::new());
    let busy = RwSignal::new(Busy::Idle);

    // Bumped after an export so the new zip shows up without a reload.
    let (reload_zips, set_reload_zips) = signal(0u32);

    // The router handle is installed once the socket starts, so asking any
    // earlier fails with "router handle not installed". Tracking the
    // connection state makes this run when there is something to ask.
    Effect::new(move |_| {
        let _ = reload_zips.get();
        if crate::plexget_conn_state() != ConnState::Connected {
            return;
        }
        leptos::task::spawn_local(async move {
            match fetch_export_zips().await {
                Ok(reply) => set_zips.set(Some(reply.zips)),
                Err(e) => {
                    show_popup(format!("Couldn't list export zips: {e:?}"));
                }
            }
        });
    });

    let on_export = move |_| {
        busy.set(Busy::Exporting);
        show_popup("Started export...".to_string());
        leptos::task::spawn_local(async move {
            match router_handle::send(ClientCommand::Export).await {
                Ok(_) => {
                    show_popup("Export saved to Downloads folder".to_string());
                    set_reload_zips.update(|n| *n = n.wrapping_add(1));
                }
                Err(e) => {
                    show_popup(format!("Export failed: {e:?}"));
                }
            }
            busy.set(Busy::Idle);
        });
    };

    let on_import = move |_| {
        let zip_path = chosen_path.get_untracked();
        busy.set(Busy::Importing);
        show_popup("Started import...".to_string());
        leptos::task::spawn_local(async move {
            match import_pages_from_export_zip(zip_path).await {
                Ok(()) => {
                    show_popup("Import done, you are in lonewolf, reconcile back".to_string());
                }
                Err(e) => {
                    show_popup(format!("Import failed: {e:?}"));
                }
            }
            busy.set(Busy::Idle);
        });
    };

    let has_zips = move || zips.with(|z| z.as_ref().is_some_and(|z| !z.is_empty()));

    view! {
        <div class="impex-page">
            <h2>"Import / Export"</h2>
            <section class="impex-card">
                <h3>"Export"</h3>
                <p>"Save your pages as a zip in the server's Downloads folder."</p>
                <button
                    class="impex-btn"
                    disabled=move || busy.get() != Busy::Idle
                    on:click=on_export
                >
                    {move || if busy.get() == Busy::Exporting { "Exporting..." } else { "Export All Pages" }}
                </button>
            </section>

            <section class="impex-card">
                <h3>"Import"</h3>
                <p>"Load pages from an export zip."</p>
                <p hidden=has_zips>
                    {move || if zips.with(Option::is_none) { "Export list not loaded" } else { "No exports yet" }}
                </p>
                <select
                    hidden=move || !has_zips()
                    disabled=move || busy.get() != Busy::Idle
                    prop:value=move || chosen_path.get()
                    on:change=move |ev| set_chosen_path.set(event_target_value(&ev))
                >
                    <option value="">"Pick an export zip"</option>
                    {move || {
                        zips.get()
                            .unwrap_or_default()
                            .into_iter()
                            .map(|zip| view! { <option value=zip.path.clone()>{zip.file_name}</option> })
                            .collect_view()
                    }}
                </select>
                <button
                    class="impex-btn impex-btn--danger"
                    disabled=move || busy.get() != Busy::Idle || chosen_path.with(String::is_empty)
                    on:click=on_import
                >
                    {move || if busy.get() == Busy::Importing { "Importing..." } else { "Import Selected Zip" }}
                </button>
            </section>
        </div>
    }
}