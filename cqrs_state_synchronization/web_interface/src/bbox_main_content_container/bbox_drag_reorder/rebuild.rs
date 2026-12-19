use super::layout::{
    BLOCK_W, LayoutBlock, HIDDEN_STEP, PAGE_TOP, PAGE_W, UNMEASURED_HEIGHT, page_x, stage_height,
};
use super::rapier_world::{PAGE_ID_BASE, RapierWorld};

pub fn rebuild_world(rapier: &RapierWorld, blocks: &[LayoutBlock], page_count: usize) {
    // Each page is one fixed collider spanning the page's column. `page_order`
    // counts a block as on that page only if the block's top edge falls inside
    // this collider, so the collider has to reach past the bottom-most block.
    //
    // It used to be a flat 20000, which silently lost every block below
    // y around 20024 — roughly 350 blocks at the usual spacing. Lost blocks
    // dropped out of `page_order`, so `current_arrangement` came back short,
    // every props update looked like a structural change, every keystroke
    // forced a full rebuild, and `commit` in apply_heights/apply_move never
    // saw them. Deriving it from the content means the band always covers
    // what exists. Fixed bodies, nothing simulated, so a taller collider
    // costs nothing.
    let region_h = (stage_height(blocks) - PAGE_TOP).max(0.0);

    let mut tuples: Vec<(usize, (f32, f32), (f32, f32))> = blocks
        .iter()
        .map(|b| {
            let h = if b.hidden {
                HIDDEN_STEP
            } else if b.measured {
                b.h
            } else {
                UNMEASURED_HEIGHT
            };
            (b.internal_id, (b.x, b.target_y), (BLOCK_W, h))
        })
        .collect();
    for page in 0..page_count {
        let x0 = page_x(page) - 16.0;
        let x1 = page_x(page) + PAGE_W + 16.0;
        tuples.push((PAGE_ID_BASE + page, (x0, PAGE_TOP), (x1 - x0, region_h)));
    }
    rapier.rebuild(&tuples);
}
