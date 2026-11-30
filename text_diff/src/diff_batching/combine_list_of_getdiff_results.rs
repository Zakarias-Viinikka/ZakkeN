use crate::diff_logic::{self, DiffResult};

#[uniffi::export]
pub fn combine_getdiff_results(list: Vec<diff_logic::DiffResult>) -> Vec<diff_logic::DiffResult> {
    let list = list.into_iter();
    let mut list: Vec<Option<diff_logic::DiffResult>> = list.map(Some).collect();
    let mut final_list: Vec<DiffResult> = Vec::new();
    let mut i = 0;
    while i < list.len() {
        'block: {
            let mut item = match list[i].take() {
                Some(item) => item,
                None => break 'block,
            };
            let mut ctr = 1;

            loop {
                if !item_ahead_in_bounds(i + ctr, &list) {
                    break;
                }

                let item_ahead = &list[i + ctr];

                if item_ahead.is_none() {
                    break;
                }

                let possible_combine = makes_sense_to_combine(&item, item_ahead.as_ref().unwrap());
                if possible_combine {
                    let item_ahead = list[i + ctr].take().unwrap();
                    match (item, item_ahead) {
                        (
                            DiffResult::Insert(insert_1_text, insert_1_position),
                            DiffResult::Insert(insert_2_text, _),
                        ) => {
                            let new_text = format!("{insert_1_text}{insert_2_text}");
                            item = DiffResult::Insert(new_text, insert_1_position);
                        }
                        (
                            DiffResult::Delete(delete_1_text, delete_1_position),
                            DiffResult::Delete(delete_2_text, delete_2_position),
                        ) => {
                            // Same index: the second delete took the character
                            // that followed the first, so append. Lower index:
                            // Backspace, it took the one before, so prepend.
                            // The combined text is applied to the text as it
                            // was before the run started, so it has to be in
                            // original order and start at the lower index.
                            let new_text = if delete_2_position == delete_1_position {
                                format!("{delete_1_text}{delete_2_text}")
                            } else {
                                format!("{delete_2_text}{delete_1_text}")
                            };
                            let new_position = delete_1_position.min(delete_2_position);
                            item = DiffResult::Delete(new_text, new_position);
                        }
                        _ => unreachable!(),
                    }
                    ctr = ctr + 1;
                } else {
                    break;
                }
            }
            final_list.push(item);
            i = i + ctr;
        }
    }
    final_list
}

fn item_ahead_in_bounds(i: usize, list: &[Option<diff_logic::DiffResult>]) -> bool {
    i < list.len()
}

fn makes_sense_to_combine(a: &DiffResult, b: &DiffResult) -> bool {
    match (a, b) {
        (DiffResult::Insert(a_text, a_pos), DiffResult::Insert(b_text, b_pos)) => {
            if b_text.contains(" ") || b_text.contains("\n") {
                return false;
            }
            a_pos + a_text.chars().count() as u32 == *b_pos //makes sure endposition of text a is startposition of text b
        }
        (DiffResult::Delete(_, a_pos), DiffResult::Delete(b_text, b_pos)) => {
            // Each result is relative to the text the ones before it left
            // behind, so a delete's position is an index into the already
            // shortened text, not into the original. A run is contiguous only
            // when the next delete hits the same index (Delete key, or any
            // forward remove) or the index just before the run (Backspace).
            //
            // Comparing the end of a against the start of b, which is the
            // Insert rule above, is wrong here. After removing
            // [a_pos, a_pos + a_len) the character that used to sit at
            // a_pos + a_len now sits at a_pos + a_len - 1, so a b that starts
            // where a ends is one character away from it in the original text.
            let b_len = b_text.chars().count() as u32;
            *b_pos == *a_pos || *b_pos + b_len == *a_pos
        }
        _ => false,
    }
}

//cargo test --target x86_64-unknown-linux-gnu
#[cfg(test)]
mod tests {
    use super::*;
    use crate::diff_logic::DiffResult;

    // --- helpers (position-aware) ---
    fn ins(s: &str, pos: u32) -> DiffResult {
        DiffResult::Insert(s.to_string(), pos)
    }
    fn del(s: &str, pos: u32) -> DiffResult {
        DiffResult::Delete(s.to_string(), pos)
    }
    fn rep(old: &str, new: &str, pos: u32) -> DiffResult {
        DiffResult::Replace {
            old_text: old.to_string(),
            new_text: new.to_string(),
            position: pos,
        }
    }

    // --- boundary ---

    #[test]
    fn empty_list_returns_empty() {
        assert_eq!(combine_getdiff_results(vec![]), vec![]);
    }

    // --- core combine ---

    #[test]
    fn three_inserts_combine() {
        assert_eq!(
            combine_getdiff_results(vec![ins("a", 0), ins("b", 1), ins("c", 2)]),
            vec![ins("abc", 0)]
        );
    }

    // These positions are indexes into the text each delete left behind, so
    // 0, 1, 2 on "abc" removes original characters 0, then 2, then 1 — not a
    // run. Combining them as Delete("abc", 0) would remove characters 0, 1, 2
    // and take the wrong text. It used to combine, on the Insert adjacency
    // rule.
    #[test]
    fn deletes_at_ascending_positions_do_not_combine() {
        assert_eq!(
            combine_getdiff_results(vec![del("a", 0), del("b", 1), del("c", 2)]),
            vec![del("a", 0), del("b", 1), del("c", 2)]
        );
    }

    // Holding Backspace: each delete takes the character just before the
    // previous one, so the combined text is in reverse arrival order and
    // starts at the lowest position. "abc" -> "a" removing c at 2 then b at 1.
    #[test]
    fn backspace_run_combines_into_original_order() {
        assert_eq!(
            combine_getdiff_results(vec![del("c", 2), del("b", 1), del("a", 0)]),
            vec![del("abc", 0)]
        );
    }

    // Holding Delete: every delete hits the same index, because removing the
    // character there pulls the next one into it. "abc" -> "c".
    #[test]
    fn delete_key_run_combines_at_one_position() {
        assert_eq!(
            combine_getdiff_results(vec![del("a", 0), del("b", 0), del("c", 0)]),
            vec![del("abc", 0)]
        );
    }

    // Two deletes that are genuinely adjacent in the original text, removed
    // left to right: "abcd" minus a at 0 leaves "bcd", b is now at 0.
    #[test]
    fn two_adjacent_left_to_right_deletes_combine() {
        assert_eq!(
            combine_getdiff_results(vec![del("a", 0), del("b", 0)]),
            vec![del("ab", 0)]
        );
    }

    #[test]
    fn insert_then_delete_do_not_combine() {
        assert_eq!(
            combine_getdiff_results(vec![ins("a", 0), del("b", 1)]),
            vec![ins("a", 0), del("b", 1)]
        );
    }

    // --- position adjacency ---

    #[test]
    fn non_adjacent_inserts_do_not_combine() {
        assert_eq!(
            combine_getdiff_results(vec![ins("a", 5), ins("b", 99)]),
            vec![ins("a", 5), ins("b", 99)]
        );
    }

    #[test]
    fn adjacent_inserts_combine() {
        assert_eq!(
            combine_getdiff_results(vec![ins("a", 5), ins("b", 6)]),
            vec![ins("ab", 5)]
        );
    }

    // --- whitespace rule ---

    #[test]
    fn insert_with_space_blocks_combine() {
        assert_eq!(
            combine_getdiff_results(vec![ins("a", 0), ins("b c", 1)]),
            vec![ins("a", 0), ins("b c", 1)]
        );
    }

    #[test]
    fn insert_with_newline_blocks_combine() {
        assert_eq!(
            combine_getdiff_results(vec![ins("a", 0), ins("\n", 1)]),
            vec![ins("a", 0), ins("\n", 1)]
        );
    }

    #[test]
    fn leading_space_insert_still_combines() {
        // only the incoming fragment is checked, so " " + "a" merges
        assert_eq!(
            combine_getdiff_results(vec![ins(" ", 0), ins("a", 1)]),
            vec![ins(" a", 0)]
        );
    }

    #[test]
    fn deletes_have_no_whitespace_rule() {
        // Same index, so a genuine run: "ab c" minus a at 0 leaves "b c" at 0.
        assert_eq!(
            combine_getdiff_results(vec![del("a", 0), del("b c", 0)]),
            vec![del("ab c", 0)]
        );
    }

    // --- breaks and boundaries ---

    #[test]
    fn runs_separated_by_nodiff() {
        assert_eq!(
            combine_getdiff_results(vec![
                ins("a", 0),
                ins("b", 1),
                DiffResult::NoDiff,
                ins("c", 5),
                ins("d", 6),
            ]),
            vec![ins("ab", 0), DiffResult::NoDiff, ins("cd", 5)]
        );
    }

    // --- non-combining variants ---

    #[test]
    fn replaces_do_not_combine() {
        assert_eq!(
            combine_getdiff_results(vec![rep("a", "x", 0), rep("b", "y", 1)]),
            vec![rep("a", "x", 0), rep("b", "y", 1)]
        );
    }

    // --- pathological ---

    #[test]
    fn all_whitespace_inserts_never_combine() {
        assert_eq!(
            combine_getdiff_results(vec![ins(" ", 0), ins(" ", 1), ins(" ", 2)]),
            vec![ins(" ", 0), ins(" ", 1), ins(" ", 2)]
        );
    }
}
