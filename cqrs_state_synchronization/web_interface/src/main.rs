use leptos::prelude::*;
use leptos::task::spawn_local;
use leptos_router::components::{Route, Router, Routes};
use leptos_router::path;

use web_interface::complex_state::batcher_handle;
use web_interface::complex_state::page_input_queue::{
    plexset_page_input_queue_caller_handle, spawn_task_and_get_handles,
};
use web_interface::db::{cached_ids, init};
use web_interface::expose_methods_main;
use web_interface::leptos_components::disabled_pages::DisabledPagesPage;
use web_interface::leptos_components::imp_or_export::ImpOrExport;
use web_interface::leptos_components::main_content::MainContent;
use web_interface::leptos_components::make_template_page::MakeTemplatePage;
use web_interface::leptos_components::main_menu::MainMenu;
use web_interface::leptos_components::navigation_owner::NavigationOwner;
use web_interface::leptos_components::reconcile_page::ReconcilePage;
use web_interface::leptos_components::setup_guard::SetupGuard;
use web_interface::leptos_components::setup_page::SetupPage;
use web_interface::leptos_components::small_components::AppBorder;
use web_interface::leptos_components::small_components::popup::CoolPopup;
use web_interface::markdown_conversion::main_for_turning_raw_browser_input_into_queued_page_input::main_for_turning_raw_browser_input_into_queued_page_input;
use web_interface::page_input_executor::run_executor;
use web_interface::page_state::{OpenPages, Page, PageLoadState};
use web_interface::vec_embed::spawn_task_to_recalc_vec_embeddings_every_minute;

use web_internal_db::db_gui::db_gui_main;

fn main() {
    console_error_panic_hook::set_once();
    mount_to_body(App);
}

fn connection_refresh_guard(open_pages: OpenPages) {
    Effect::new(move |_| {
        let _ = cached_ids::INIT_DONE.get();
        let _ = cached_ids::SESSION_ID.get_untracked();
        let _ = cached_ids::USER_ID.get();
        web_interface::owner_of_interacting_with_server::connect_to_socket(open_pages);
    });
}

#[component]
fn App() -> impl IntoView {
    let tables_ready = RwSignal::new(false);

    batcher_handle::init();
    let (page_input_queue_caller_handle, page_input_queue_executor_handle) =
        spawn_task_and_get_handles();
    plexset_page_input_queue_caller_handle(page_input_queue_caller_handle);
    spawn_local(run_executor(page_input_queue_executor_handle));
    main_for_turning_raw_browser_input_into_queued_page_input();
    web_interface::owner_of_interacting_with_server::main_for_reconnecting_automatically::spawn_task_to_auto_reconnect();

    let open_pages = OpenPages {
        page1: Page::new(String::new()),
        page2: Page::new(String::new()),
        two_pages: RwSignal::new(false),
    };
    provide_context(open_pages);

    Effect::new(move |_| {
        spawn_local(async move {
            init::init_all().await;
            cached_ids::INIT_DONE.set(true);
            tables_ready.set(true);
        });
    });

    spawn_task_to_recalc_vec_embeddings_every_minute(open_pages);

    connection_refresh_guard(open_pages);

    expose_methods_main!();

    view! {
        <AppBorder>
            {move || {
                if !tables_ready.get() {
                    return view! { <div>"Loading..."</div> }.into_any();
                }
                view! {
                    <Router>
                        <main>
                            <Routes fallback=|| "Not found.">
                                <Route path=path!("/") view=MainMenu/>
                                <Route path=path!("/Menu") view=MainMenu/>
                                <Route path=path!("/DbGui") view=db_gui_main::DbGui/>
                                <Route path=path!("/MainContent/:page_id") view=MainContentRoute/>
                                <Route path=path!("/setup") view=SetupPage/>
                                <Route path=path!("/MakeTemplate") view=MakeTemplatePage/>
                                <Route path=path!("/reconcile") view=ReconcilePage/>
                                <Route path=path!("/imp_or_export") view=ImpOrExport/>
                                <Route path=path!("/disabled_pages") view=DisabledPagesPage/>
                            </Routes>
                            <SetupGuard/>
                            <CoolPopup/>
                            <MainForNavigatingFromTheTester/>
                            <NavigationOwner/>
                        </main>
                    </Router>
                }.into_any()
            }}
        </AppBorder>
    }
}

#[component]
fn MainForNavigatingFromTheTester() -> impl IntoView {
    web_interface::method_navigate!();
    ()
}

#[component]
fn MainContentRoute() -> impl IntoView {
    let params = leptos_router::hooks::use_params_map();
    let open = expect_context::<OpenPages>();

    Effect::new(move |_| {
        let page_id = params.get().get("page_id").unwrap_or_default();
        if page_id.is_empty() {
            return;
        }
        if open.page1.page_id.get_untracked() == page_id {
            return;
        }
        //this is a leptos batch. not related to text_diff batcher
        // expresses: "let me do all these changes and only run related effects once im done"
        let right_has_it = open.page2.page_id.get_untracked() == page_id;
        batch(move || {
            open.page1.page_id.set(page_id);
            open.page1.boss_of_yrs.set(None);
            open.page1.blocks.set(Vec::new());
            open.page1.preload_request.set(None);
            open.page1.preload_response.set(None);
            open.page1.page_state.set(PageLoadState::Loading);
            if right_has_it {
                open.close_right();
            }
        });
    });

    view! { <MainContent/> }
}
