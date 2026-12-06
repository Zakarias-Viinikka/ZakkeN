use leptos::prelude::*;
use server_protocol::ExportZip;
use shared_internals::ClientCommand;

use crate::complex_state::router_handle;
use crate::owner_of_interacting_with_server::ConnState;
use crate::leptos_components::small_components::popup::show_popup;
use crate::owner_of_interacting_with_server::import_requests::fetch_export_zips;
use crate::owner_of_interacting_with_server::main_for_importing_pages_from_export_zip::import_pages_from_export_zip;

#[component]
pub fn ImpOrExport() -> impl IntoView {
    // The zips live on the server's disk. The browser can't list that
    // folder, so the server names the files and the client only ever sends
    // back one of the paths it was handed.
    let (zips, set_zips) = signal(Vec::<ExportZip>::new());
    let (chosen_path, set_chosen_path) = signal(String::new());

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
                Ok(reply) => set_zips.set(reply.zips),
                Err(e) => {
                    show_popup(format!("Couldn't list export zips: {e:?}"));
                }
            }
        });
    });

    let on_export = move |_| {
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
        });
    };

    let on_import = move |_| {
        let zip_path = chosen_path.get_untracked();
        if zip_path.is_empty() {
            show_popup("Pick an export zip to import".to_string());
            return;
        }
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
        });
    };

    view! {
        <div style="padding: 24px;">
            <h2>"Import / Export"</h2>
            <div style="margin-top: 16px;">
                <button
                    style="padding: 8px 16px; cursor: pointer;"
                    on:click=on_export
                >
                    "Export All Pages"
                </button>
            </div>

            <div style="margin-top: 16px;">
                <select
                    prop:value=move || chosen_path.get()
                    on:change=move |ev| set_chosen_path.set(event_target_value(&ev))
                >
                    <option value="">"Pick an export zip"</option>
                    {move || {
                        zips.get()
                            .into_iter()
                            .map(|zip| view! { <option value=zip.path.clone()>{zip.file_name}</option> })
                            .collect_view()
                    }}
                </select>
                <button
                    style="padding: 8px 16px; cursor: pointer;"
                    on:click=on_import
                >
                    "Import Selected Zip"
                </button>
            </div>
        </div>
    }
}