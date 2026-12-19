//! The two text markers, and the selection derived from them.
//!
//! A marker is a position, not a selection. Marker 1 and marker 2 are
//! independent of each other and either can be placed or moved without the
//! other; the selection is whatever lies between them in document order. That
//! is what lets a span cross blocks, which the editors cannot do on their own:
//! every block is its own CodeMirror with its own document, and a CodeMirror
//! selection does not reach outside one document.
//!
//! Positions are UTF-16 code units, the same unit CodeMirror, `CaretPlace::At`,
//! `LastEditInfo` and `BlockInputEvent` use.
//!
//! The state is owned by `DragReorderContainer`, because that is where
//! `last_edit` lives and placing a marker means copying it.
use leptos::prelude::*;

use crate::complex_state::Block;
use crate::markdown_conversion::cm::MarkerOverlay;

/// One marker: which block it is in, and where in that block's text.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TextMarker {
    pub block_id: String,
    pub position: usize,
}

/// A piece of the selection that lies inside one block.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SelectionSegment {
    pub block_id: String,
    pub from: usize,
    pub to: usize,
}

/// Marker state shared with every block's editor.
#[derive(Clone, Copy)]
pub struct MarkerState {
    pub marker1: RwSignal<Option<TextMarker>>,
    pub marker2: RwSignal<Option<TextMarker>>,
    /// The page's blocks in document order, with their text. The selection is
    /// derived from this order, not from anything an editor knows: a block's
    /// place on the page is the drag box's business.
    pub blocks: Signal<Vec<Block>>,
}

impl MarkerState {
    /// What one block's editor should draw: its own badges, and the part of
    /// the selection that falls inside it.
    pub fn overlay_for_block(&self, block_id: &str) -> MarkerOverlay {
        MarkerOverlay {
            badges: self.badges_in_block(block_id),
            highlight: self.highlight_in_block(block_id),
        }
    }

    /// True when both markers exist and at least one piece of the span is
    /// non-empty.
    ///
    /// Two markers that both sit at a block edge give segments that are all
    /// zero-length. That is not a selection: there is nothing to copy, cut or
    /// delete, and counting it as one is how a delete empties two whole blocks
    /// for no reason.
    pub fn has_selection(&self) -> bool {
        match self.selection_segments() {
            Some(segments) => segments.iter().any(|s| s.from < s.to),
            None => false,
        }
    }

    /// The selection as one string, block by block joined with newlines.
    /// `None` when there is no selection. An empty piece at either edge is
    /// dropped, so selecting from the end of one block to the start of a later
    /// one does not produce a leading or trailing newline.
    pub fn copy_text(&self) -> Option<String> {
        let segments = self.selection_segments()?;
        let blocks = self.blocks.get();
        let mut pieces: Vec<String> = Vec::new();
        for (index, segment) in segments.iter().enumerate() {
            let text = blocks
                .iter()
                .find(|b| b.block_id == segment.block_id)
                .map(|b| b.content.as_str())
                .unwrap_or("");
            let piece = utf16_slice(text, segment.from, segment.to);
            let is_edge = index == 0 || index == segments.len() - 1;
            if is_edge && piece.is_empty() {
                continue;
            }
            pieces.push(piece);
        }
        let joined = pieces.join("\n");
        if joined.is_empty() {
            return None;
        }
        Some(joined)
    }

    /// Badges to draw in one block: (which marker, UTF-16 position), sorted by
    /// position so two markers at the same spot draw in a fixed order.
    fn badges_in_block(&self, block_id: &str) -> Vec<(String, usize)> {
        let mut out = Vec::new();
        if let Some(m) = self.marker1.get() {
            if m.block_id == block_id {
                out.push(("1".to_string(), m.position));
            }
        }
        if let Some(m) = self.marker2.get() {
            if m.block_id == block_id {
                out.push(("2".to_string(), m.position));
            }
        }
        out.sort_by_key(|(option, pos)| (*pos, option.clone()));
        out
    }

    fn highlight_in_block(&self, block_id: &str) -> Option<(usize, usize)> {
        let segments = self.selection_segments()?;
        segments
            .into_iter()
            .find(|s| s.block_id == block_id)
            .filter(|s| s.from < s.to)
            .map(|s| (s.from, s.to))
    }

    /// The whole selection, block by block, in document order. `None` when
    /// there are not two markers, when either marker's block is gone, or when
    /// both markers sit in the same place (that is a marker, not a selection).
    pub fn selection_segments(&self) -> Option<Vec<SelectionSegment>> {
        let m1 = self.marker1.get()?;
        let m2 = self.marker2.get()?;
        let blocks = self.blocks.get();

        let idx1 = blocks.iter().position(|b| b.block_id == m1.block_id)?;
        let idx2 = blocks.iter().position(|b| b.block_id == m2.block_id)?;

        let (first, second) = if idx1 < idx2 || (idx1 == idx2 && m1.position <= m2.position) {
            (idx1, idx2)
        } else {
            (idx2, idx1)
        };
        let (start, end) = if first == idx1 {
            (&m1, &m2)
        } else {
            (&m2, &m1)
        };

        if start.block_id == end.block_id && start.position == end.position {
            return None;
        }

        let mut segments = Vec::new();
        if first == second {
            let len = utf16_len(&blocks[first].content);
            let from = start.position.min(len);
            let to = end.position.min(len).max(from);
            segments.push(SelectionSegment {
                block_id: start.block_id.clone(),
                from,
                to,
            });
        } else {
            for block in blocks.iter().take(second + 1).skip(first) {
                let len = utf16_len(&block.content);
                let from = if block.block_id == start.block_id {
                    start.position.min(len)
                } else {
                    0
                };
                let to = if block.block_id == end.block_id {
                    end.position.min(len)
                } else {
                    len
                };
                segments.push(SelectionSegment {
                    block_id: block.block_id.clone(),
                    from,
                    to,
                });
            }
        }
        Some(segments)
    }
}

/// `text` cut down to the UTF-16 range `from..to`. Not `split_utf16`: that
/// cuts at two points and hands back both sides, which is not the middle.
fn utf16_slice(text: &str, from: usize, to: usize) -> String {
    let units: Vec<u16> = text.encode_utf16().collect();
    let from = from.min(units.len());
    let to = to.clamp(from, units.len());
    String::from_utf16_lossy(&units[from..to])
}

fn utf16_len(text: &str) -> usize {
    text.encode_utf16().count()
}

/// Where a marker ends up after its block's text changed.
///
/// Same approach as the Android lab's `shiftMarkerOnEdit`: find the common
/// prefix and the common suffix of the two texts, and decide by which side of
/// the change the marker was on. A marker left of the change stays put, one
/// right of it moves with the length delta, and one inside the changed region
/// collapses to the start of the change.
pub fn shift_marker_on_edit(old_idx: usize, old_text: &str, new_text: &str) -> usize {
    let old: Vec<u16> = old_text.encode_utf16().collect();
    let new: Vec<u16> = new_text.encode_utf16().collect();
    if old == new {
        return old_idx.min(new.len());
    }

    let mut prefix = 0;
    while prefix < old.len() && prefix < new.len() && old[prefix] == new[prefix] {
        prefix += 1;
    }

    let mut suffix = 0;
    while suffix < (old.len() - prefix)
        && suffix < (new.len() - prefix)
        && old[old.len() - 1 - suffix] == new[new.len() - 1 - suffix]
    {
        suffix += 1;
    }

    let result = if old_idx <= prefix {
        old_idx
    } else if old_idx >= old.len() - suffix {
        let moved = old_idx as isize + (new.len() as isize - old.len() as isize);
        moved.max(0) as usize
    } else {
        prefix
    };
    result.min(new.len())
}

/// Keep both markers glued to their spot in a block whose text the user just
/// changed. Called from the container's input wrapper, before the app sees the
/// event. A marker in another block is untouched: that text did not change.
pub fn shift_markers_for_block(state: MarkerState, event: &crate::complex_state::BlockInputEvent) {
    let shift_one = |signal: RwSignal<Option<TextMarker>>| {
        let Some(marker) = signal.get_untracked() else {
            return;
        };
        if marker.block_id != event.block_id {
            return;
        };
        let position = shift_marker_on_edit(marker.position, &event.old_text, &event.new_text);
        signal.set(Some(TextMarker {
            block_id: marker.block_id,
            position,
        }));
    };
    shift_one(state.marker1);
    shift_one(state.marker2);
}
