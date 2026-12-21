mod blocks;
mod groups;
mod move_block;
mod move_group_cross_page;
mod pages;

pub use blocks::{add_block, delete_block};
pub use groups::{create_group, move_group, remove_group, set_block_meta};
pub use move_block::{move_block, move_block_to_another_page};
pub use move_group_cross_page::move_group_to_another_page;
pub use pages::{
    change_main_menu_status, create_new_main_menu_page, create_new_page, disable_page, edit_title,
    enable_page, update_vec_embed,
};
