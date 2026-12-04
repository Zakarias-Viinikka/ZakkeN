//! Data types the page input queue passes around. No logic.
//!
//! `QueuedInput` is one captured piece of user intent (typed character, key,
//! pointer down) or one instruction to the executor (place the caret, push
//! content into an editor). Each carries a `seq` and the time it was captured,
//! so a trace line can name the item and say how long it waited.
//!
//! Offsets in `CaretPlace::At` are UTF-16 code units, always. CodeMirror uses
//! UTF-16; Rust byte or char offsets must never reach a caret position.
//!
//! # The three rules, written once, for both clients
//!
//! Android shares `editor.js` and mirrors this shape, so these are stated in
//! terms of "the editor", "the block" and "the mirror", not in terms of any one
//! platform's widgets.
//!
//! **The item set.** User input reaches the queue as `TypedText`,
//! `KeyPress` or `UserPointedAtEditor`; caret placement reaches it as
//! `PlaceCaret` (from a structural callback, or from anything that moves the
//! caret) and pushing text in reaches it as `ReconcileBlockWithContent`.
//! Nothing else is queueable, and everything in the set is applied strictly in
//! capture order. Native-only input stays native and is not in the set: IME
//! composition and dead keys (they cannot be held and still land in the focused
//! editor), and undo/redo, paste, cut, select-all and mouse dragging.
//!
//! **The target rule.** An item applies to `current_target` when that is set,
//! and otherwise to the block whose editor the input physically happened in.
//! There is no third choice and no fallback to "whatever is focused": input
//! applied to a block it was not meant for is the bug this queue exists to
//! remove. `current_target` is set when a caret placement completes and when a
//! pointerdown is applied, and cleared when the queue goes idle, so a stale
//! target cannot outlive a burst. Input for a block whose editor never becomes
//! ready is dropped (the queue is dropped with it) rather than delivered
//! somewhere else.
//!
//! **The reconcile rule.** The editor holds the text; the block's content signal
//! is a mirror of it. Rust text enters the editor by exactly one path: push the
//! mirror into the editor only if (1) the mirror differs from the text the
//! editor last reported, and (2) the editor's current text equals that last
//! reported text. If the editor has moved ahead on its own — an unreported
//! native change such as composition — it is left alone. The editor wins when
//! they conflict, because typed characters cannot be recovered and remote text
//! can. After a push, the "last reported" mark becomes the pushed text, so the
//! resulting change event reads as an echo instead of as a user edit.

/// Millisecond timestamp for tracing. `std::time::Instant` panics on wasm
/// ("time not implemented on this platform"), so every capture and apply stamp
/// uses the browser clock instead.
pub fn now_ms() -> f64 {
    js_sys::Date::now()
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum CaretPlace {
    Start,
    End,
    /// UTF-16 code unit offset.
    At(usize),
}

/// Where the caret should end up after a structural intent. Sent by the item the
/// executor is currently applying, through the caller handle's
/// `push_place_caret` / `push_stay_where_you_are`. The queue owner forwards it to
/// the executor as `CaretDestinationForTheItemThatIsInFlight` while the executor
/// is busy; it never lands in the queue itself.
#[derive(Clone, Debug, PartialEq)]
pub enum CaretDestination {
    PlaceCaretAt { block_id: String, place: CaretPlace },
    StayWhereYouAre,
}

#[derive(Clone, Debug)]
pub enum QueuedInput {
    /// A printable character typed into a specific editor.
    TypedText {
        seq: u64,
        captured_at: f64,
        physical_editor_id: String,
        text: String,
    },
    /// A whitelisted key press (Enter, Backspace, Delete, arrows, Home, End).
    KeyPress {
        seq: u64,
        captured_at: f64,
        physical_editor_id: String,
        key: String,
        modifiers: KeyModifiers,
    },
    /// A pointerdown on a block. Sets `current_target` and may restore focus.
    UserPointedAtEditor {
        seq: u64,
        captured_at: f64,
        physical_editor_id: String,
    },
    /// The editor committed text on its own (IME composition on a soft
    /// keyboard). The text is ALREADY in the editor, so this is a report from
    /// the editor, not a command to it: the executor writes the app's copy from
    /// it and never inserts anything.
    ///
    /// Its opposite number is `ReconcileBlockWithContent`, which carries the
    /// app's text into the editor. Same two texts, opposite direction. Keeping
    /// them separate is what stops a committed word from being inserted twice.
    EditorReportedText {
        seq: u64,
        captured_at: f64,
        physical_editor_id: String,
        text: String,
        /// UTF-16 offset of the caret after the commit.
        caret: usize,
    },
    /// An instruction to the executor: put the caret somewhere. Comes from
    /// `complex_state::focus::at_start/at_end/at_pos`, which every structural
    /// callback and main_for_inserting_link_to_existing_page call.
    PlaceCaret {
        seq: u64,
        captured_at: f64,
        block_id: String,
        place: CaretPlace,
    },
    /// Push `content` into the block's editor, if the reconcile rule allows it.
    /// Triggered by the Effect in markdown_conversion.rs when the content signal
    /// changed from outside the editor (remote merge, split, merge).
    ReconcileBlockWithContent {
        seq: u64,
        captured_at: f64,
        block_id: String,
        attempts_so_far: u32,
    },
}

impl QueuedInput {
    pub fn seq(&self) -> u64 {
        match self {
            QueuedInput::TypedText { seq, .. }
            | QueuedInput::KeyPress { seq, .. }
            | QueuedInput::UserPointedAtEditor { seq, .. }
            | QueuedInput::EditorReportedText { seq, .. }
            | QueuedInput::PlaceCaret { seq, .. }
            | QueuedInput::ReconcileBlockWithContent { seq, .. } => *seq,
        }
    }

    pub fn captured_at(&self) -> f64 {
        match self {
            QueuedInput::TypedText { captured_at, .. }
            | QueuedInput::KeyPress { captured_at, .. }
            | QueuedInput::UserPointedAtEditor { captured_at, .. }
            | QueuedInput::EditorReportedText { captured_at, .. }
            | QueuedInput::PlaceCaret { captured_at, .. }
            | QueuedInput::ReconcileBlockWithContent { captured_at, .. } => *captured_at,
        }
    }

    /// Short name for trace lines.
    pub fn kind_name(&self) -> &'static str {
        match self {
            QueuedInput::TypedText { .. } => "typed_text",
            QueuedInput::KeyPress { .. } => "key_press",
            QueuedInput::UserPointedAtEditor { .. } => "user_pointed_at_editor",
            QueuedInput::EditorReportedText { .. } => "editor_reported_text",
            QueuedInput::PlaceCaret { .. } => "place_caret",
            QueuedInput::ReconcileBlockWithContent { .. } => "reconcile_block_with_content",
        }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct KeyModifiers {
    pub shift: bool,
    pub ctrl: bool,
    pub alt: bool,
    pub meta: bool,
}

/// Everything the caller handle can send to the owner. `StayWhereYouAre` has no
/// `QueuedInput` form on purpose: it is only ever a reply to an item that is
/// already in flight, and while idle there is nothing for it to reply to.
pub enum InputToTheQueueOwner {
    Input(QueuedInput),
    StayWhereYouAre,
}

/// What the queue owner tells the executor. The other direction (the executor
/// saying an item is done) is a separate channel on the executor handle; it
/// never travels back through this enum.
pub enum ExecutorMessage {
    ApplyThisItem(QueuedInput),
    /// Forwarded from the owner while an item is in flight. `PlaceCaret` and
    /// `StayWhereYouAre` arrive here from focus::* and by-pass the queue, so a
    /// structural item's caret destination is not queued behind the typed
    /// characters that follow it.
    CaretDestinationForTheItemThatIsInFlight(CaretDestination),
    /// Nothing in flight and nothing queued. The executor clears `current_target`.
    QueueWentIdle,
}

/// The executor's ack, sent on
/// `ExecutorHandle::tx_tell_the_queue_owner_the_current_item_is_fully_applied`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ItemOutcome {
    Finished,
    /// The target block's editor never became reachable. The owner clears the
    /// queue and logs the count.
    FailedAndQueuedInputShouldBeDropped,
}
