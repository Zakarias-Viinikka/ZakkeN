use my_yrs_lib::{EditTarget, TextEdit, yrs_wrapper::PositionToInsert};
use serde::{Deserialize, Serialize};

#[derive(uniffi::Enum, Serialize, Deserialize, Clone, Debug)]
pub enum LoveLetterSketch {
    EditBlock {
        text_edit: TextEdit,
        edit_target: EditTarget,
        target_page_id: String,
        block_id: String,
    },
    CreateNewBlock {
        position_to_insert: PositionToInsert,
        target_page_id: String,
    },
    CreateNewBlockWithId {
        block_id: String,
        position_to_insert: PositionToInsert,
        target_page_id: String,
    },
    RemoveBlock {
        block_id: String,
        target_page_id: String,
    },
    MoveBlock {
        block_id: String,
        target_page_id: String,
        new_frac_position: String,
    },
    DisablePage {
        page_id: String,
    },
    CreateNewPage {
        page_id: String,
        is_main_menu_page: bool,
    },
    EnablePage {
        page_id: String,
    },
    CreateGroup {
        group_start_block_id: String,
        group_end_block_id: String,
        target_page_id: String,
    },
    RemoveGroup {
        group_start_block_id: String,
        group_end_block_id: String,
        target_page_id: String,
    },
    /// A whole group (start, children, end) moved to a new place on its own
    /// page, in the order given in `block_ids`.
    MoveGroup {
        block_ids: Vec<String>,
        target_page_id: String,
    },
    /// No yrs doc involved: the flag lives in two tables, see
    /// `update_pages_is_main_menu_page` and `mark_all_blocks_for_page_main_menu_status`.
    ChangeMainMenuStatus {
        page_id: String,
        is_main_menu_page: bool,
    },
}
