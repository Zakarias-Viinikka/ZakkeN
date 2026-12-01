use smart_frac_index::frac_core;
use yrs::{Array, ArrayRef, ReadTxn};

use super::block_lookup::{frac_position_at, frac_position_by_id};
use crate::yrs_error::YrsError;

pub(crate) fn compute_new_frac_position_in<T: ReadTxn>(
    array: &ArrayRef,
    txn: &T,
    block_id_of_above: Option<&str>,
    block_id_of_below: Option<&str>,
) -> Result<String, YrsError> {
    match (block_id_of_above, block_id_of_below) {
        (Some(above), Some(below)) => {
            let above_frac = frac_position_by_id(array, txn, above)?;
            let below_frac = frac_position_by_id(array, txn, below)?;
            Ok(frac_core::key_between(&above_frac, &below_frac)?)
        }
        (Some(above), None) => {
            let above_frac = frac_position_by_id(array, txn, above)?;
            Ok(frac_core::key_after(&above_frac)?)
        }
        (None, Some(below)) => {
            let below_frac = frac_position_by_id(array, txn, below)?;
            Ok(frac_core::key_before(&below_frac)?)
        }
        (None, None) => Err(crate::generic_error!(
            "at least one neighbour is required",
            "compute_new_frac_position_in"
        )),
    }
}

/// The frac for a block being inserted into the array at `insert_at`.
///
/// The two ends do not use the array's order. Block order is the frac, not the
/// array, and the two can disagree: `Between` sets a block's frac from its
/// neighbours and never reorders the array, so a block moved towards the end of
/// a page sits at the end by frac while still being early in the array. Reading
/// position `len - 1` for an append therefore picked a block that was not the
/// last one, and the "append" landed somewhere in the middle.
///
/// So the ends ask for the frac that is actually highest or lowest. That is a
/// full scan, and it only happens on the two end inserts; the middle case still
/// reads its two neighbours directly.
pub(crate) fn get_new_frac_position<T: ReadTxn>(
    array: &ArrayRef,
    txn: &T,
    insert_at: u32,
    len: u32,
) -> Result<String, YrsError> {
    if len == 0 {
        return Ok(frac_core::key_at_start());
    }
    if insert_at == 0 {
        let first = lowest_frac_position(array, txn)?;
        return Ok(frac_core::key_before(&first)?);
    }
    if insert_at == len {
        let last = highest_frac_position(array, txn)?;
        return Ok(frac_core::key_after(&last)?);
    }
    let prev = frac_position_at(array, txn, (insert_at - 1) as usize)?;
    let next = frac_position_at(array, txn, insert_at as usize)?;
    Ok(frac_core::key_between(&prev, &next)?)
}

/// The lowest frac position in the array, by frac order rather than by array
/// position. Compared as strings, which is the order the rest of the app uses
/// and which the frac tests in `smart_frac_index` establish matches Fracindex
/// order.
fn lowest_frac_position<T: ReadTxn>(array: &ArrayRef, txn: &T) -> Result<String, YrsError> {
    let mut lowest: Option<String> = None;
    for frac in every_frac_position(array, txn)? {
        if lowest.as_deref().map(|l| frac.as_str() < l).unwrap_or(true) {
            lowest = Some(frac);
        }
    }
    lowest.ok_or_else(|| {
        crate::generic_error!(
            "the array has elements but none of them is a block with a frac position",
            "lowest_frac_position"
        )
    })
}

/// The highest frac position in the array. See `lowest_frac_position`.
fn highest_frac_position<T: ReadTxn>(array: &ArrayRef, txn: &T) -> Result<String, YrsError> {
    let mut highest: Option<String> = None;
    for frac in every_frac_position(array, txn)? {
        if highest
            .as_deref()
            .map(|h| frac.as_str() > h)
            .unwrap_or(true)
        {
            highest = Some(frac);
        }
    }
    highest.ok_or_else(|| {
        crate::generic_error!(
            "the array has elements but none of them is a block with a frac position",
            "highest_frac_position"
        )
    })
}

/// Every block's frac position. Elements that are not a block map, or that have
/// no frac, are skipped rather than failing: one malformed element should not
/// stop an append from finding the end of the page.
fn every_frac_position<T: ReadTxn>(array: &ArrayRef, txn: &T) -> Result<Vec<String>, YrsError> {
    let mut out = Vec::with_capacity(array.len(txn) as usize);
    for block in array.iter(txn) {
        let Ok(block_map) = block.cast::<yrs::MapRef>() else {
            continue;
        };
        if let Some(frac) =
            super::block_lookup::string_field(&block_map, txn, super::keys::FRAC_POSITION_KEY)
        {
            out.push(frac);
        }
    }
    Ok(out)
}
