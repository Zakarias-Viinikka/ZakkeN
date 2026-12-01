#[derive(Debug, PartialEq, uniffi::Enum, Clone)]
pub enum DiffResult {
    Insert(String, u32),
    Delete(String, u32),
    Replace {
        old_text: String,
        new_text: String,
        position: u32,
    },
    NoDiff,
}

#[uniffi::export]
pub fn get_diff(old_text: &str, new_text: &str) -> DiffResult {
    let first_deviation = find_first_deviation(old_text, new_text);

    if first_deviation.identical_strings {
        return DiffResult::NoDiff;
    }

    let old_len = old_text.chars().count();
    let new_len = new_text.chars().count();
    let prefix_len = first_deviation.position;

    // How many characters the two strings share at the end. The reverse
    // walk returns `max_len - suffix_len`, so `max_len - position` is the
    // suffix length. Cap it at `min(old_len, new_len) - prefix_len`:
    // without the cap, a shared suffix can reach backwards past the
    // shared prefix and the two middles would come out negative. That
    // happens when one string is prefix and suffix of the other, e.g.
    // old "a\n\n" -> new "a\n\n\n", or old "XYXY" -> new "XY".
    let last_deviation = find_last_deviation(old_text, new_text);
    let max_len = get_longest_str_len(old_text, new_text);
    let suffix_len_uncapped = if last_deviation.identical_strings {
        0
    } else {
        max_len - last_deviation.position
    };
    let suffix_len = suffix_len_uncapped.min(old_len.min(new_len).saturating_sub(prefix_len));

    // The part that actually changed, on each side. Reading *both*
    // matters: picking one side's middle by comparing the two strings'
    // total lengths (as this function used to) drops the inserted text
    // whenever the middle replacement is shorter than the selection it
    // replaces, and drops the deleted text when it is longer.
    let old_middle =
        string_from_diff_result(old_text, prefix_len, old_len - prefix_len - suffix_len);
    let new_middle =
        string_from_diff_result(new_text, prefix_len, new_len - prefix_len - suffix_len);

    match (old_middle.is_empty(), new_middle.is_empty()) {
        // Unreachable: identical middles on both sides would have been
        // caught by `find_first_deviation`.
        (true, true) => DiffResult::NoDiff,
        (true, false) => DiffResult::Insert(new_middle, prefix_len as u32),
        (false, true) => DiffResult::Delete(old_middle, prefix_len as u32),
        (false, false) => DiffResult::Replace {
            old_text: old_middle,
            new_text: new_middle,
            position: prefix_len as u32,
        },
    }
}

fn find_first_deviation(old_text: &str, new_text: &str) -> DeviationResult {
    let mut old_text = old_text.chars();
    let mut new_text = new_text.chars();
    let mut position = 0;

    loop {
        let next_old_char = old_text.next();
        let next_new_char = new_text.next();
        if next_old_char != next_new_char {
            return DeviationResult {
                position,
                identical_strings: false,
            };
        } else {
            position += 1;
        }

        if next_old_char.is_none() || next_new_char.is_none() {
            return DeviationResult {
                position: 0,
                identical_strings: true,
            };
        }
    }
}

fn find_last_deviation(old_text: &str, new_text: &str) -> DeviationResult {
    let mut position = get_longest_str_len(old_text, new_text);
    let mut old_text = old_text.chars().rev();
    let mut new_text = new_text.chars().rev();

    loop {
        let next_old_char = old_text.next();
        let next_new_char = new_text.next();
        if next_old_char != next_new_char {
            return DeviationResult {
                position,
                identical_strings: false,
            };
        } else {
            if next_old_char.is_none() || next_new_char.is_none() {
                return DeviationResult {
                    position: 0,
                    identical_strings: true,
                };
            }

            position -= 1;
        }
    }
}

fn string_from_diff_result(old_text: &str, position_to_start_from: usize, amount: usize) -> String {
    let result: String = old_text
        .chars()
        .skip(position_to_start_from)
        .take(amount)
        .collect();

    result
}

fn get_longest_str_len(str1: &str, str2: &str) -> usize {
    let len1 = str1.chars().count();
    let len2 = str2.chars().count();
    if len1 > len2 { len1 } else { len2 }
}

struct DeviationResult {
    position: usize,
    identical_strings: bool,
}

/*
 * cargo test --lib diff_logic --target x86_64-unknown-linux-gnu -- --nocapture
 */
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_string_from_diff_result_1() {
        let old_text = "abcdef";
        let position_to_start_from = 0;
        let amount = 1;
        let result = string_from_diff_result(old_text, position_to_start_from, amount);
        assert_eq!(result, "a");
    }

    #[test]
    fn test_string_from_diff_result_2() {
        let old_text = "abcdef";
        let position_to_start_from = 3;
        let amount = 3;
        let result = string_from_diff_result(old_text, position_to_start_from, amount);
        assert_eq!(result, "def");
    }

    #[test]
    fn test_find_first_deviation() {
        let old_text = "fruit";
        let new_text = "fruitywuity";
        let result = find_first_deviation(old_text, new_text);
        assert_eq!(result.position, 5);
    }

    #[test]
    fn test_find_last_deviation() {
        let old_text = "fruit";
        let new_text = "fruitywuity";
        let result = find_last_deviation(old_text, new_text);
        assert_eq!(result.position, 11);
    }

    #[test]
    fn get_diff_insert() {
        let old_text = "abcdef";
        let new_text = "abcdefgh";
        let result = get_diff(old_text, new_text);
        assert_eq!(result, DiffResult::Insert("gh".to_string(), 6));
    }

    #[test]
    fn test_get_diff_delete() {
        let old_text = "abcdefgh";
        let new_text = "abcdef";
        let result = get_diff(old_text, new_text);
        assert_eq!(result, DiffResult::Delete("gh".to_string(), 6));
    }

    #[test]
    fn test_get_diff_no_diff() {
        let old_text = "abcdef";
        let new_text = "abcdef";
        let result = get_diff(old_text, new_text);
        assert_eq!(result, DiffResult::NoDiff);
    }

    #[test]
    fn test_get_longest_str_len() {
        let str1 = "abc";
        let str2 = "defgh";
        let result = get_longest_str_len(str1, str2);
        assert_eq!(result, 5);
    }

    #[test]
    fn test_get_longest_str_len2() {
        let str1 = "defgh";
        let str2 = "blg";
        let result = get_longest_str_len(str1, str2);
        assert_eq!(result, 5);
    }

    #[test]
    fn test_replace() {
        let before = "abc";
        let after = "zzz";
        let result = get_diff(before, after);
        let expected_result = DiffResult::Replace {
            old_text: "abc".to_string(),
            new_text: "zzz".to_string(),
            position: 0,
        };
        assert_eq!(result, expected_result);
    }

    // Audit bug #1. Select "il" in "Milk", type "X": old shorter by 1, so the
    // old code took the Delete branch and emitted only Delete("il", 1). The "X"
    // never reached yrs and a reload showed "Mk".
    #[test]
    fn replacing_a_selection_with_shorter_text_keeps_the_typed_text() {
        assert_eq!(
            get_diff("Milk", "MXk"),
            DiffResult::Replace {
                old_text: "il".to_string(),
                new_text: "X".to_string(),
                position: 1,
            }
        );
    }

    // The reverse: select "X", type "YY". Old new is longer, old code emitted
    // only Insert("YY", 2) and never deleted the "X".
    #[test]
    fn replacing_a_selection_with_longer_text_deletes_the_selection() {
        assert_eq!(
            get_diff("abXcd", "abYYcd"),
            DiffResult::Replace {
                old_text: "X".to_string(),
                new_text: "YY".to_string(),
                position: 2,
            }
        );
    }

    // A pure insert in the middle stays an Insert, not a Replace.
    #[test]
    fn middle_insert_is_not_a_replace() {
        assert_eq!(
            get_diff("abcd", "abXYcd"),
            DiffResult::Insert("XY".to_string(), 2)
        );
    }

    // A pure delete in the middle stays a Delete, not a Replace.
    #[test]
    fn middle_delete_is_not_a_replace() {
        assert_eq!(
            get_diff("abXYcd", "abcd"),
            DiffResult::Delete("XY".to_string(), 2)
        );
    }

    // One string is both prefix and suffix of the other. The shared suffix
    // must not eat into the shared prefix.
    #[test]
    fn shared_suffix_does_not_overlap_shared_prefix() {
        assert_eq!(
            get_diff("a\n\n", "a\n\n\n"),
            DiffResult::Insert("\n".to_string(), 3)
        );
    }
}
