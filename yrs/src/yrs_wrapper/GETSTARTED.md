# yrs_wrapper: where things live

For "how do I insert / edit / move a block", read `yrs/README.md`.
This file is about the folder: which file holds what, and where a new
thing goes.

## The shape of a page

A page is one yrs `Doc` with one array under `BLOCKS_KEY` ("blocks").
Each element of the array is a map with four fields (keys in `keys.rs`):

    id             String        the block id
    text           XmlText       the content
    meta           String        opaque to this crate
    frac_position  String        hex string, decides the order

Block order is `frac_position` (ties broken by id), NOT array position.
The array index is just insertion order. `find_block` returns an array
index, which is not the position the block is shown at. Anything that
needs display order goes through `get_entire_page`, which sorts.

## Files

mod.rs
    Declares the modules (all private) and re-exports the public API.
    A new public item has to be added to a `pub use` here, and to the
    `pub use` in `src/lib.rs` if the outside world should see it as
    `my_yrs_lib::Thing`.

boss.rs
    `BossOfYrs` and every method on it. This is the public surface for a
    single page: inserts, reads, edits, delete, move, snapshot, merge.
    Almost everything you'd call lives here. Only private function:
    `insert_block_into_doc`, shared by the two insert methods.

types.rs
    Plain data types that cross the boundary: `Block`, `TextEdit`,
    `EditTarget`, `PositionToInsert`.

keys.rs
    The key constants above, plus `generate_unique_key` (used for page
    ids and block ids).

block_lookup.rs
    Read helpers that work on an array and a transaction: `find_block`,
    `get_block_map_at`, `string_field`, `read_block_at`,
    `frac_position_at`, `frac_position_by_id`. If a method needs to dig
    a block or a field out of the doc, look here first.

frac_position.rs
    Computes the frac for a block that is being inserted or moved.
    `compute_new_frac_position_in` takes neighbour ids (used by `Between`
    and `move_block`). `get_new_frac_position` is the array-position
    version used for `AtEnd`; the two ends scan every frac for the real
    highest/lowest, because array order and frac order can disagree.
    The actual key maths is in the `smart_frac_index` crate, not here.

text_edit.rs
    `apply_edit`, behind `edit_text_block`. `EditTarget::Text` edits the
    XmlText; positions are in characters and get converted to the byte
    offsets yrs wants. `EditTarget::Meta` rewrites the whole meta string.

snapshots.rs
    Free functions, not methods on the boss: `doc_from_snapshot`,
    `create_bookmark`, `generate_diff_snapshot`. (`snapshot()`,
    `merge_with_snapshot()` and `merge_with()` ARE methods, in boss.rs.)

apply_update.rs
    `apply_update_bytes`: decode a yrs update and apply it to a doc.
    Used by every path that takes bytes in.

errors.rs
    Error helpers and the macros every method uses (see below).

freeze_doc_main/
    `freeze_doc_builder(boss)` copies a boss's blocks (in order) into
    plain data (`FreezeDocInput`). `freeze_doc(input)` builds a fresh
    boss from that data: a new doc with the same blocks and ids, and no
    edit history. Files inside: `freeze_doc_builder.rs`,
    `freeze_doc_core.rs`, `freeze_internals.rs` (the data types and the
    rebuild), `destruct_input.rs` (unpacks the input struct).

## Outside this folder (in yrs/src/)

    anti_deadlock.rs     `prevent_deadlock`, wrapped by `guarded!`
    yrs_error.rs         `YrsError`, `ErrorInfo`, `DeadlockPrediction`
    yrs_active_pages.rs  `YrsActivePages` (active/deleted page tracking)
    lib.rs               top-level re-exports

## The macros (errors.rs)

All are `#[macro_export]`, so they are called as `crate::name!`.

    guarded!(method, closure)   wraps the body in the deadlock guard.
                                Every BossOfYrs method body goes in one.
    read_doc!(lock, method)     takes the RwLock<Doc> read guard, or
                                returns a "lock poisoned" error.
    write_doc!(lock, method)    same, write guard.
    generic_error!(msg, method) builds `YrsError::GenericError`.
    lock_poisoned!(method)      what read_doc!/write_doc! use internally.

`internal_error(msg, method)` is a plain function that builds
`YrsError::YrsInternalError`. It is for failures coming out of yrs
itself (decode/apply), and is `pub(crate)`.

The method name you pass is only used in the error message, so make it
the name of the function you're in.

## Adding a new method to BossOfYrs

Put it in boss.rs, inside the `#[uniffi::export] impl BossOfYrs` block,
and copy the closest existing method. The pattern is:

    pub fn my_method(self: Arc<Self>, ...) -> Result<T, YrsError> {
        crate::guarded!("my_method", move || {
            let doc = crate::read_doc!(self.doc, "my_method");
            let array = doc.get_or_insert_array(BLOCKS_KEY.to_string());
            let txn = doc.transact();
            // ... use the helpers from block_lookup.rs ...
        })
    }

Notes from the existing methods:

- Methods that only read, and the two insert methods, take `read_doc!`.
  Edit, delete, move, set_frac_position and the merges take `write_doc!`.
  Copy whichever matches what you're doing.
- Methods take `self: Arc<Self>` (uniffi requirement).
- Any type in the signature needs a uniffi derive (`uniffi::Record`,
  `uniffi::Enum`, `uniffi::Object`) or it won't compile.
- If you need a lookup that doesn't exist yet, add it to
  block_lookup.rs as a `pub(crate)` function generic over `T: ReadTxn`
  and call it from boss.rs.
- Don't hold a transaction across a call that opens another one on the
  same doc. Existing methods scope the lookup in a `{ ... }` block and
  open a new transaction afterwards.

## Tests

`yrs/tests/` has the integration tests, `yrs/src/test.rs` has a few
in-crate ones.
