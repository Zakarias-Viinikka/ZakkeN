uniffi::setup_scaffolding!();

pub mod add_block;
pub mod create_group;
pub mod create_page;
pub mod delete_block;
pub mod diff_result_to_text_edit_conversion;
pub mod disable_page;
pub mod edit_block;
pub mod edit_block_meta;
pub mod enable_page;
pub mod move_block;
pub mod move_group;
pub mod remove_group;
pub mod shared;
pub mod uniffi_exports;

pub use add_block::{EveryBlockInExistenceInsertCtx, EverythingForAddBlock, add_block};
pub use create_page::{
    BlocksToInsertCtx, EverythingToInsertForNewPage, NormalBlock, PagesInsertCtx, TitleBlock,
    create_page,
};
pub use create_group::{EverythingForCreateGroup, create_group};
pub use delete_block::{EverythingForDeleteBlock, delete_block};
pub use remove_group::{EverythingForRemoveGroup, remove_group};
pub use disable_page::{EverythingForDisablePage, disable_page};
pub use edit_block::{EveryBlockInExistenceUpdateCtx, EverythingForEditBlock, edit_block};
pub use edit_block_meta::{EverythingForEditBlockMeta, edit_block_meta};
pub use enable_page::{EverythingForEnablePage, enable_page};
pub use move_block::{EverythingForMoveBlock, move_block};
pub use move_group::{EverythingForMoveGroup, MoveGroupFrac, move_group};
pub use shared::{ClientLoveLetterInsertCtx, PagesUpdateCtx};

pub mod merge_page;
pub use merge_page::{
    ExistingBlock, FinalBlock, MergePlan, NewPageInfo, ReconcileOp, build_merge_blob,
    build_merge_disable, build_merge_enable, build_merge_new_page,
};
pub mod import_page;
pub use import_page::build_import_page;
