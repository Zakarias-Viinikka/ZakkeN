use leptos::prelude::*;

// the way a thing is finally done, is by returning information
// about what should be done in a callback.
// each different action has a different callback
// TitleMatch is the params for the callback
// for linking to existing page
#[derive(Clone)]
pub struct TitleMatch {
    pub title: String,
    pub page_id: String,
}


// Everything the marker widget needs from the container that owns the marker
// state: which of the two markers exist, and the three actions it can
// trigger. The callbacks are `()` because the container reads `last_edit` and
// the marker signals itself.
#[derive(Clone)]
pub struct MarkerMenuHandles {
    pub has_marker1: Signal<bool>,
    pub has_marker2: Signal<bool>,
    /// Both markers exist and the span between them is not empty. Gates the
    /// three selection actions in the marker menu.
    pub has_selection: Signal<bool>,
    pub place_marker1: Callback<()>,
    pub place_marker2: Callback<()>,
    pub clear_markers: Callback<()>,
    pub copy_selection: Callback<()>,
    pub cut_selection: Callback<()>,
    pub delete_selection: Callback<()>,
    pub group_selection: Callback<()>,
}

//sets which part of the menu is active.
// wrapped in an option so "None" means the default
#[derive(Clone)]
pub enum MenuOption {
    MakeNewPageAndLinkToIt,
    LinkToExistingPage,
    MarkerMenu,
    DeleteGroup,
}
