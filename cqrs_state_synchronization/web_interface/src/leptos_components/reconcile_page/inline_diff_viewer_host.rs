//! Caller pov: hosts the `DiffViewer` for a picked page. Done and the
//! numbered box both save this page's love letters and close it. Back
//! closes without saving this visit. Reset returns to the picker.

use std::sync::Arc;

use block_diff_viewer_leptos::{
    DiffViewer, FinishHandle, PageBlocksForTheViewer, PickedSide, ViewerOutput,
};
use leptos::prelude::*;
use my_yrs_lib::BossOfYrs;

#[component]
pub fn InlineDiffViewerHost(
    number: usize,
    server_page: PageBlocksForTheViewer,
    client_page: PageBlocksForTheViewer,
    kept_side: PickedSide,
    server_page_boss: Arc<BossOfYrs>,
    show_reset: bool,
    on_reset: Callback<()>,
    on_back: Callback<()>,
    on_close: Callback<ViewerOutput>,
) -> impl IntoView {
    let client_count = client_page.blocks.len();
    let server_count = server_page.blocks.len();
    let server_signal = RwSignal::new(Some(server_page));
    let client_signal = RwSignal::new(client_page);
    let kept_side_signal = RwSignal::new(kept_side);
    let boss_signal = RwSignal::new(Some(server_page_boss));
    let (output, set_output) = signal(ViewerOutput::default());
    let handle = FinishHandle::new();
    let handle_for_close = handle.clone();
    let handle_for_done = handle.clone();

    let on_finished = Callback::new(move |_: ()| on_close.run(output.get_untracked()));

    view! {
        <div class="rp-host">
            <div class="rp-host-toolbar">
                <button
                    class="rp-host-number-box"
                    type="button"
                    title="close and save"
                    on:click=move |_| handle_for_close.finish_and_write_the_result()
                >
                    {number}
                </button>
                <span class="rp-host-counts">
                    {format!("{} left · {} right", server_count, client_count)}
                </span>
                <span class="rp-host-hint">
                    "left: discarded · right: kept (editable, draggable)"
                </span>
                <span class="rp-host-legend">
                    <span class="rp-host-legend-item">
                        <span class="rp-host-legend-dot" style="background: rgb(210, 80, 80);"></span>
                        "deleted"
                    </span>
                    <span class="rp-host-legend-item">
                        <span class="rp-host-legend-dot" style="background: rgb(80, 180, 80);"></span>
                        "inserted"
                    </span>
                    <span class="rp-host-legend-item">
                        <span class="rp-host-legend-dot" style="background: rgb(100, 160, 220);"></span>
                        "edited"
                    </span>
                    <span class="rp-host-legend-item">
                        <span class="rp-host-legend-dot" style="background: rgb(170, 120, 220);"></span>
                        "moved"
                    </span>
                </span>
                <button on:click=move |_| on_back.run(())>"Back"</button>
                <Show when=move || show_reset>
                    <button on:click=move |_| on_reset.run(())>"Reset"</button>
                </Show>
                <button
                    class="rp-host-btn-primary"
                    on:click=move |_| handle_for_done.finish_and_write_the_result()
                >
                    "Done"
                </button>
            </div>
            <div class="rp-host-body">
                <DiffViewer
                    server_page=server_signal
                    client_page=client_signal
                    kept_side=kept_side_signal
                    server_page_boss=boss_signal
                    output=set_output
                    handle=handle
                    on_finished=on_finished
                />
            </div>
        </div>
    }
}