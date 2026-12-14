//! Pure group structure over a page's rows. No DOM, no signals.
//!
//! A group is two rows in the flat, frac-ordered list: a group_start and a
//! group_end sharing a group_id. The rows between them are its children. The
//! role lives in each row's meta JSON; a row with empty, unreadable or
//! unrecognized meta is a plain text row.
//!
//! An unbalanced group is a logical error and must never happen (a group is
//! created and removed in one letter carrying both rows). These functions
//! still must not panic or loop if one shows up: a start with no end is
//! ignored by `group_spans`, an end with no start is ignored the same way.

use serde_json::Value;

use crate::complex_state::BlockRow;

const GROUP_ROLE: &str = "group_role";
const GROUP_ID: &str = "group_id";
const HIDE_GROUP: &str = "hide_group";
const START: &str = "start";
const END: &str = "end";

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum RowKind {
    Text,
    GroupStart { group_id: String, hide_group: bool },
    GroupEnd { group_id: String },
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct GroupSpan {
    pub group_id: String,
    pub start_idx: usize,
    pub end_idx: usize,
    pub hide_group: bool,
}

/// What a row's meta says it is.
pub fn kind_of(row: &BlockRow) -> RowKind {
    let Ok(value) = serde_json::from_str::<Value>(&row.meta) else {
        return RowKind::Text;
    };
    let Some(group_role) = value.get(GROUP_ROLE).and_then(Value::as_str) else {
        return RowKind::Text;
    };
    let Some(group_id) = value.get(GROUP_ID).and_then(Value::as_str) else {
        return RowKind::Text;
    };
    match group_role {
        START => RowKind::GroupStart {
            group_id: group_id.to_string(),
            hide_group: value
                .get(HIDE_GROUP)
                .and_then(Value::as_bool)
                .unwrap_or(false),
        },
        END => RowKind::GroupEnd {
            group_id: group_id.to_string(),
        },
        _ => RowKind::Text,
    }
}

pub fn group_start_meta(group_id: &str, hide_group: bool) -> String {
    serde_json::json!({
        "group_role": "start",
        "group_id": group_id,
        "hide_group": hide_group,
    })
    .to_string()
}

pub fn group_end_meta(group_id: &str) -> String {
    serde_json::json!({
        "group_role": "end",
        "group_id": group_id,
    })
    .to_string()
}

/// Every group on the page, in row order. Unpaired marker rows are left out.
pub fn group_spans(rows: &[BlockRow]) -> Vec<GroupSpan> {
    let kinds: Vec<RowKind> = rows.iter().map(kind_of).collect();
    group_spans_from_kinds(&kinds)
}

pub fn group_spans_from_kinds(kinds: &[RowKind]) -> Vec<GroupSpan> {
    let mut spans = Vec::new();
    let mut open: Vec<(String, usize, bool)> = Vec::new();

    for (idx, kind) in kinds.iter().enumerate() {
        match kind {
            RowKind::Text => {}
            RowKind::GroupStart {
                group_id,
                hide_group,
            } => open.push((group_id.clone(), idx, *hide_group)),
            RowKind::GroupEnd { group_id } => {
                if let Some(pos) = open.iter().position(|(id, _, _)| id == group_id) {
                    let (id, start_idx, hide) = open.remove(pos);
                    spans.push(GroupSpan {
                        group_id: id,
                        start_idx,
                        end_idx: idx,
                        hide_group: hide,
                    });
                }
            }
        }
    }

    spans.sort_by_key(|s| s.start_idx);
    spans
}

/// The group whose area contains `idx`: its group_start row or one of its
/// children. A group_end is the bottom edge, not an area.
pub fn group_span_containing(rows: &[BlockRow], idx: usize) -> Option<GroupSpan> {
    group_spans(rows)
        .into_iter()
        .find(|s| s.start_idx <= idx && idx < s.end_idx)
}

/// Whether the group is due for removal: it has no children left and its
/// group_start text has been emptied too. A group whose title still holds
/// text stays even with no children; the title goes first, then the group.
pub fn group_is_empty(rows: &[BlockRow], span: &GroupSpan) -> bool {
    let no_children = !((span.start_idx + 1)..span.end_idx)
        .any(|i| matches!(kind_of(&rows[i]), RowKind::Text));
    let title_emptied = rows
        .get(span.start_idx)
        .map(|r| r.content.is_empty())
        .unwrap_or(false);
    no_children && title_emptied
}

/// Whether the caret may sit on this row: never a group_end, and never a
/// child of a collapsed group. The group_start itself is caret-eligible; it
/// holds editable text.
pub fn is_caret_eligible(rows: &[BlockRow], idx: usize) -> bool {
    let Some(row) = rows.get(idx) else {
        return false;
    };
    if matches!(kind_of(row), RowKind::GroupEnd { .. }) {
        return false;
    }
    let spans = group_spans(rows);
    !spans
        .iter()
        .any(|s| s.hide_group && s.start_idx < idx && idx < s.end_idx)
}

pub fn caret_eligible_row_below(rows: &[BlockRow], idx: usize) -> Option<usize> {
    ((idx + 1)..rows.len()).find(|&i| is_caret_eligible(rows, i))
}

pub fn caret_eligible_row_above(rows: &[BlockRow], idx: usize) -> Option<usize> {
    (0..idx).rev().find(|&i| is_caret_eligible(rows, i))
}

/// The nearest row above `idx` that holds editable text: a real block or a
/// group_start (its title is editable text). Skips group_end rows and hidden
/// children, so Backspace at the start of a block after a collapsed group
/// lands in that group's title.
pub fn text_row_above(rows: &[BlockRow], idx: usize) -> Option<usize> {
    (0..idx).rev().find(|&i| {
        matches!(kind_of(&rows[i]), RowKind::Text | RowKind::GroupStart { .. })
            && is_caret_eligible(rows, i)
    })
}

/// Whether a group over rows `first_idx..=last_idx` would touch an existing
/// group: any row in the range is a group marker, or the range overlaps a
/// group span. A range touching an existing group refuses the group action.
pub fn range_touches_existing_group(rows: &[BlockRow], first_idx: usize, last_idx: usize) -> bool {
    let spans = group_spans(rows);
    let has_marker = (first_idx..=last_idx)
        .any(|i| !matches!(kind_of(&rows[i]), RowKind::Text));
    has_marker
        || spans
            .iter()
            .any(|s| s.start_idx <= last_idx && s.end_idx >= first_idx)
}

/// Defensive check: every marker row pairs up. Only tests and sanity checks
/// should need this.
pub fn groups_are_balanced(rows: &[BlockRow]) -> bool {
    let marker_rows = rows
        .iter()
        .filter(|r| !matches!(kind_of(r), RowKind::Text))
        .count();
    let spans = group_spans(rows);
    spans.len() * 2 == marker_rows
}

#[cfg(test)]
mod tests {
    use super::*;

    fn text(id: &str) -> BlockRow {
        row(id, "")
    }

    fn row(id: &str, meta: &str) -> BlockRow {
        BlockRow {
            block_id: id.to_string(),
            page_id: "p".to_string(),
            content: String::new(),
            is_title: false,
            meta: meta.to_string(),
        }
    }

    fn start(id: &str, group_id: &str, hide: bool) -> BlockRow {
        row(id, &group_start_meta(group_id, hide))
    }

    fn end(id: &str, group_id: &str) -> BlockRow {
        row(id, &group_end_meta(group_id))
    }

    fn g2() -> Vec<BlockRow> {
        vec![
            text("a"),
            start("s", "g1", false),
            text("c1"),
            text("c2"),
            end("e", "g1"),
            text("b"),
        ]
    }

    #[test]
    fn kind_parses_meta_and_treats_garbage_as_text() {
        assert_eq!(kind_of(&text("x")), RowKind::Text);
        assert_eq!(kind_of(&row("x", "not json")), RowKind::Text);
        assert_eq!(kind_of(&row("x", r#"{"group_role":"end"}"#)), RowKind::Text);
        assert_eq!(
            kind_of(&start("x", "g1", true)),
            RowKind::GroupStart {
                group_id: "g1".to_string(),
                hide_group: true
            }
        );
        assert_eq!(
            kind_of(&end("x", "g1")),
            RowKind::GroupEnd {
                group_id: "g1".to_string()
            }
        );
    }

    #[test]
    fn span_covers_start_through_end() {
        let rows = g2();
        let spans = group_spans(&rows);
        assert_eq!(spans.len(), 1);
        assert_eq!(spans[0].start_idx, 1);
        assert_eq!(spans[0].end_idx, 4);
        assert_eq!(spans[0].group_id, "g1");
        assert!(!spans[0].hide_group);
    }

    #[test]
    fn caret_skips_group_end_and_collapsed_children() {
        let rows = g2();
        assert_eq!(caret_eligible_row_below(&rows, 0), Some(1));
        assert_eq!(caret_eligible_row_below(&rows, 1), Some(2));
        assert_eq!(caret_eligible_row_below(&rows, 2), Some(3));
        assert_eq!(caret_eligible_row_below(&rows, 3), Some(5));
        assert_eq!(caret_eligible_row_above(&rows, 5), Some(3));
        assert_eq!(caret_eligible_row_above(&rows, 0), None);

        let mut collapsed = g2();
        collapsed[1] = start("s", "g1", true);
        assert_eq!(caret_eligible_row_below(&collapsed, 1), Some(5));
        assert_eq!(caret_eligible_row_above(&collapsed, 5), Some(1));
        assert!(!is_caret_eligible(&collapsed, 2));
        assert!(is_caret_eligible(&collapsed, 1));
    }

    #[test]
    fn group_area_and_empty() {
        let rows = g2();
        assert_eq!(group_span_containing(&rows, 0), None);
        assert!(group_span_containing(&rows, 1).is_some());
        assert!(group_span_containing(&rows, 3).is_some());
        assert_eq!(group_span_containing(&rows, 4), None);
        assert!(!group_is_empty(&rows, &group_spans(&rows)[0]));

        let emptied = vec![text("a"), start("s", "g1", false), end("e", "g1")];
        let span = group_spans(&emptied).into_iter().next().unwrap();
        assert!(group_is_empty(&emptied, &span));

        let titled = vec![
            text("a"),
            BlockRow {
                content: "group title".to_string(),
                ..start("s", "g1", false)
            },
            end("e", "g1"),
        ];
        let span = group_spans(&titled).into_iter().next().unwrap();
        assert!(!group_is_empty(&titled, &span));
    }

    #[test]
    fn range_touching_existing_group() {
        let rows = g2();
        assert!(!range_touches_existing_group(&rows, 0, 0));
        assert!(range_touches_existing_group(&rows, 0, 2)); // ends inside
        assert!(range_touches_existing_group(&rows, 2, 3)); // lies inside
        assert!(range_touches_existing_group(&rows, 1, 4)); // contains
        assert!(!range_touches_existing_group(&rows, 5, 5));
    }

    #[test]
    fn text_row_above_skips_group_end_and_hidden_children() {
        let rows = g2();
        // below the group: skips the end marker, lands on the last child
        assert_eq!(text_row_above(&rows, 5), Some(3));
        // first child: the row above is the group_start (editable title)
        assert_eq!(text_row_above(&rows, 2), Some(1));

        let mut collapsed = g2();
        collapsed[1] = start("s", "g1", true);
        assert_eq!(text_row_above(&collapsed, 5), Some(1));
    }

    #[test]
    fn unbalanced_does_not_panic() {
        let rows = vec![text("a"), start("s", "g1", false), text("c")];
        assert!(group_spans(&rows).is_empty());
        assert!(!groups_are_balanced(&rows));
        let rows = vec![end("e", "g1"), text("a")];
        assert!(group_spans(&rows).is_empty());
        assert!(!groups_are_balanced(&rows));
        let rows = g2();
        assert!(groups_are_balanced(&rows));
    }
}
