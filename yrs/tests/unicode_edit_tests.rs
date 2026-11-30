use my_yrs_lib::yrs_wrapper::*;
use std::sync::Arc;

const TIME: &str = "";

fn page_holding(text: &str) -> (Arc<BossOfYrs>, String) {
    let boss = Arc::new(BossOfYrs::new("test_user".to_string(), TIME.into()));
    let block_id = Arc::clone(&boss)
        .insert_new_block(text.to_string(), String::new(), PositionToInsert::AtEnd)
        .expect("insert the block the test edits");
    (boss, block_id)
}

fn read_the_one_block(boss: &Arc<BossOfYrs>, block_id: &str) -> String {
    Arc::clone(boss)
        .read_block(block_id.to_string())
        .expect("read_block")
        .expect("the block is gone")
}

// "aåäö🙂end" is 8 characters and 13 bytes. The emoji is character 4, byte 7.
// Every test below sits on that gap.

#[test]
fn delete_of_one_unicode_character_removes_that_character_and_nothing_else() {
    let (boss, block_id) = page_holding("aåäö🙂end");

    Arc::clone(&boss)
        .edit_text_block(
            block_id.clone(),
            TextEdit::Delete {
                text: "🙂".to_string(),
                position: 4,
            },
            EditTarget::Text,
        )
        .expect("delete one emoji");

    assert_eq!(read_the_one_block(&boss, &block_id), "aåäöend");
}

#[test]
fn delete_of_the_tail_after_unicode_keeps_the_head_intact() {
    let (boss, block_id) = page_holding("aåäö🙂end");

    Arc::clone(&boss)
        .edit_text_block(
            block_id.clone(),
            TextEdit::Delete {
                text: "🙂end".to_string(),
                position: 4,
            },
            EditTarget::Text,
        )
        .expect("delete the tail");

    assert_eq!(read_the_one_block(&boss, &block_id), "aåäö");
}

#[test]
fn replace_after_unicode_puts_the_new_text_where_the_old_text_was() {
    let (boss, block_id) = page_holding("aåäö🙂end");

    Arc::clone(&boss)
        .edit_text_block(
            block_id.clone(),
            TextEdit::Replace {
                old_text: "åäö".to_string(),
                new_text: "X".to_string(),
                position: 1,
            },
            EditTarget::Text,
        )
        .expect("replace three accented characters");

    assert_eq!(read_the_one_block(&boss, &block_id), "aX🙂end");
}

#[test]
fn insert_after_unicode_lands_after_it() {
    let (boss, block_id) = page_holding("aåäö🙂end");

    Arc::clone(&boss)
        .edit_text_block(
            block_id.clone(),
            TextEdit::Insert {
                text: "-".to_string(),
                position: 5,
            },
            EditTarget::Text,
        )
        .expect("insert after the emoji");

    assert_eq!(read_the_one_block(&boss, &block_id), "aåäö🙂-end");
}

#[test]
fn edit_past_the_end_returns_an_error_instead_of_panicking() {
    let (boss, block_id) = page_holding("aåäö🙂end");

    let result = Arc::clone(&boss).edit_text_block(
        block_id.clone(),
        TextEdit::Delete {
            text: "n".to_string(),
            position: 99,
        },
        EditTarget::Text,
    );

    assert!(result.is_err(), "an edit past the end must not panic");
    assert_eq!(read_the_one_block(&boss, &block_id), "aåäö🙂end");
}
