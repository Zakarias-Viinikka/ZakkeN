//! `PositionToInsert::AtEnd` has to append by frac, not by array position.
//!
//! A block's place in the array and its frac position can disagree. `Between`
//! sets a block's frac from its neighbours and never reorders the array, so a
//! block moved towards the end of a page sits at the end by frac while still
//! being early in the array. Reading `frac_position_at(array, len - 1)` for an
//! append therefore picked a block that was not the last one, and the new block
//! landed in the middle.
//!
//! These tests build that disagreement directly and then check where an append
//! lands.

use my_yrs_lib::yrs_wrapper::*;
use std::sync::Arc;

const TIME: &str = "";

fn boss_holding(blocks: &[&str]) -> Arc<BossOfYrs> {
    let boss = Arc::new(BossOfYrs::new("test_user".to_string(), TIME.into()));
    for text in blocks {
        Arc::clone(&boss)
            .insert_new_block(text.to_string(), String::new(), PositionToInsert::AtEnd)
            .expect("seed block");
    }
    boss
}

/// The page in render order, which is frac order, as `(text, id)`.
fn in_render_order(boss: &Arc<BossOfYrs>) -> Vec<(String, String)> {
    Arc::clone(boss)
        .get_entire_page()
        .expect("read the page")
        .into_iter()
        .map(|b| (b.text, b.id_in_yrs))
        .collect()
}

#[test]
fn a_plain_append_lands_at_the_end() {
    let boss = boss_holding(&["a", "b", "c"]);
    let appended = Arc::clone(&boss)
        .insert_new_block("d".to_string(), String::new(), PositionToInsert::AtEnd)
        .expect("append");

    let rendered: Vec<String> = in_render_order(&boss).into_iter().map(|(t, _)| t).collect();
    assert_eq!(rendered, vec!["a", "b", "c", "d"]);

    let last_id = in_render_order(&boss).pop().expect("the page has blocks").1;
    assert_eq!(last_id, appended, "the appended block is not last by frac");
}

/// The case the fix exists for: something is moved to the end by frac, which
/// leaves the array in its old order, and then a block is appended.
#[test]
fn append_after_a_move_to_the_end_goes_after_the_moved_block() {
    let boss = boss_holding(&["a", "b", "c"]);

    let first_id = in_render_order(&boss)
        .into_iter()
        .find(|(t, _)| t == "a")
        .expect("block a")
        .1;
    let last_id = in_render_order(&boss)
        .last()
        .expect("the page has blocks")
        .1
        .clone();
    // "a" is dragged below "c". Its frac becomes the highest; the array still
    // holds a, b, c in that order.
    Arc::clone(&boss)
        .move_block(first_id, Some(last_id), None)
        .expect("move a to the end");

    let before_append: Vec<String> = in_render_order(&boss).into_iter().map(|(t, _)| t).collect();
    assert_eq!(before_append, vec!["b", "c", "a"]);

    Arc::clone(&boss)
        .insert_new_block("d".to_string(), String::new(), PositionToInsert::AtEnd)
        .expect("append");

    let rendered: Vec<String> = in_render_order(&boss).into_iter().map(|(t, _)| t).collect();
    assert_eq!(
        rendered,
        vec!["b", "c", "a", "d"],
        "the append should sit after the block that is last by frac, not after \
         whatever happens to be last in the array"
    );
}

/// The same disagreement at the other end: something moved to the top by frac
/// must stay at the top when a block is inserted at the start.
#[test]
fn insert_at_the_start_before_a_move_to_the_top() {
    let boss = boss_holding(&["a", "b", "c"]);

    let last_id = in_render_order(&boss)
        .last()
        .expect("the page has blocks")
        .1
        .clone();
    let first_id = in_render_order(&boss)
        .into_iter()
        .find(|(t, _)| t == "a")
        .expect("block a")
        .1;
    // "c" is dragged above "a". Its frac becomes the lowest; the array still
    // holds a, b, c.
    Arc::clone(&boss)
        .move_block(last_id, None, Some(first_id))
        .expect("move c to the top");

    let before: Vec<String> = in_render_order(&boss).into_iter().map(|(t, _)| t).collect();
    assert_eq!(before, vec!["c", "a", "b"]);

    Arc::clone(&boss)
        .insert_new_block("z".to_string(), String::new(), PositionToInsert::AtEnd)
        .expect("append");

    let rendered: Vec<String> = in_render_order(&boss).into_iter().map(|(t, _)| t).collect();
    assert_eq!(
        rendered,
        vec!["c", "a", "b", "z"],
        "the moved block must stay at the top and the append must still go last"
    );
}
