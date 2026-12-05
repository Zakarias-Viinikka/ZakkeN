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

//sets which part of the menu is active.
// wrapped in an option so "None" means the default
#[derive(Clone)]
pub enum MenuOption {
    MakeNewPageAndLinkToIt,
    LinkToExistingPage,
}
