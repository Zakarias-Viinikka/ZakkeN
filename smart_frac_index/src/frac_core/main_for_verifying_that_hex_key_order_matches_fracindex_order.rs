//! Does sorting these hex keys as plain strings give the same order as the
//! `Fracindex` values they came from?
//!
//! The whole storage model assumes yes. Block order is these hex strings in a
//! text column: `ORDER BY frac_position` in sqlite, and `(frac, id)` in yrs,
//! and both compare them as strings. If string order disagrees with value
//! order, blocks come back in the wrong order after a reload and nothing
//! reports it — no error, no panic, just a page that rearranged itself.
//!
//! The assumption is plausible but not obvious, which is why this exists.
//! `Fracindex` derives `Ord` on a `SmallVec<[u32; 4]>`, so it compares word by
//! word. `to_bytes` writes each word big-endian and drops trailing zero bytes,
//! and big-endian keeps word order while dropping trailing zeros keeps a
//! shorter encoding below a longer one that extends it. That is reasoning, not
//! proof, so the tests below generate real keys and compare both orders.
//!
//! No proptest dependency: the walk is driven by a small xorshift seeded with a
//! constant, so a failure reproduces exactly.
//!
//! What the walks found, 2026-11-30: string order and `Fracindex` order agree
//! everywhere they were compared. `key_between` on two identical keys does NOT
//! error — see `between_two_identical_keys_collapses_onto_them` — which is a
//! correction to what the audit guessed.

use fracindex::Fracindex;

use super::{key_after, key_at_start, key_before, key_between};
use crate::frac_core_internals::hex::hex_to_bytes;

fn value_of(hex_key: &str) -> Fracindex {
    let Some(bytes) = hex_to_bytes(hex_key) else {
        panic!("key {hex_key:?} is not valid hex, so nothing can read it back");
    };
    match Fracindex::from_bytes(&bytes) {
        Ok(value) => value,
        Err(e) => panic!("key {hex_key:?} does not parse back into a Fracindex: {e:?}"),
    }
}

/// Both orders have to agree. Returns the ordering so callers can go on to
/// assert which side of each other the two keys were meant to be.
fn assert_both_orders_agree(a: &str, b: &str) -> std::cmp::Ordering {
    let by_string = a.cmp(b);
    let by_value = value_of(a).cmp(&value_of(b));
    assert_eq!(
        by_string, by_value,
        "string order and Fracindex order disagree: {a:?} vs {b:?} \
         (by_string {by_string:?}, by_value {by_value:?})"
    );
    by_string
}

/// Deterministic xorshift. The constants only need to produce spread.
struct Rng(u64);

impl Rng {
    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }

    fn below(&mut self, n: usize) -> usize {
        (self.next_u64() % n as u64) as usize
    }
}

/// Grow a set of keys the way the app does: mostly by splitting the gap
/// between two keys that already exist.
///
/// The pool starts with more than one key on purpose. With one key there is no
/// pair to split, and an earlier version of this walk silently generated
/// nothing at all while still passing its own length check.
fn grow_pool(rng: &mut Rng, wanted: usize) -> Vec<String> {
    let start = key_at_start();
    let second = match key_after(&start) {
        Ok(k) => k,
        Err(e) => panic!("key_after on the start key failed: {e:?}"),
    };
    let before_start = match key_before(&start) {
        Ok(k) => k,
        Err(e) => panic!("key_before on the start key failed: {e:?}"),
    };
    let mut keys = vec![before_start, start, second];

    let mut attempts = 0;
    while keys.len() < wanted {
        attempts += 1;
        assert!(
            attempts < wanted * 200,
            "the pool stalled at {} keys after {attempts} attempts, so the walk \
             is not exercising anything",
            keys.len()
        );
        let i = rng.below(keys.len());
        let j = rng.below(keys.len());
        let (a, b) = if i <= j {
            (keys[i].clone(), keys[j].clone())
        } else {
            (keys[j].clone(), keys[i].clone())
        };
        if a == b {
            continue;
        }
        if let Ok(mid) = key_between(&a, &b) {
            keys.push(mid);
        }
    }
    keys
}

#[test]
fn the_start_key_sorts_before_what_comes_after_it() {
    let start = key_at_start();
    let after = match key_after(&start) {
        Ok(k) => k,
        Err(e) => panic!("key_after on the start key failed: {e:?}"),
    };
    assert_eq!(
        assert_both_orders_agree(&start, &after),
        std::cmp::Ordering::Less
    );
}

#[test]
fn before_and_after_land_on_the_side_they_claim() {
    let start = key_at_start();
    for _ in 0..200 {
        let before = match key_before(&start) {
            Ok(k) => k,
            Err(e) => panic!("key_before on the start key failed: {e:?}"),
        };
        let after = match key_after(&start) {
            Ok(k) => k,
            Err(e) => panic!("key_after on the start key failed: {e:?}"),
        };
        assert_eq!(
            assert_both_orders_agree(&before, &start),
            std::cmp::Ordering::Less
        );
        assert_eq!(
            assert_both_orders_agree(&start, &after),
            std::cmp::Ordering::Less
        );
    }
}

/// `key_between` must never hand back a key that sorts outside the two it was
/// given — that is the contract callers rely on, and unlike "strictly between"
/// it holds even when the interval has been squeezed flat.
#[test]
fn between_never_leaves_the_interval_it_was_given() {
    let mut rng = Rng(0x5eed_1234_abcd_0001);
    let keys = grow_pool(&mut rng, 150);

    let mut strictly_inside = 0;
    for _ in 0..400 {
        let i = rng.below(keys.len());
        let j = rng.below(keys.len());
        let (a, b) = if i <= j {
            (keys[i].clone(), keys[j].clone())
        } else {
            (keys[j].clone(), keys[i].clone())
        };
        if a == b {
            continue;
        }
        let Ok(mid) = key_between(&a, &b) else {
            continue;
        };
        let against_a = assert_both_orders_agree(&a, &mid);
        let against_b = assert_both_orders_agree(&mid, &b);
        assert!(
            against_a != std::cmp::Ordering::Greater,
            "key_between({a:?}, {b:?}) returned {mid:?}, which sorts after its \
             upper bound"
        );
        assert!(
            against_b != std::cmp::Ordering::Greater,
            "key_between({a:?}, {b:?}) returned {mid:?}, which sorts after its \
             upper bound"
        );
        if against_a == std::cmp::Ordering::Less && against_b == std::cmp::Ordering::Less {
            strictly_inside += 1;
        }
    }
    assert!(
        strictly_inside > 100,
        "only {strictly_inside} of the splits landed strictly inside their \
         interval, so this is not testing the interesting case"
    );
}

/// The case the audit flagged: two devices splitting the same pair at the same
/// time get the identical key, because the split is deterministic.
///
/// The audit guessed the next insert between those two would error because the
/// interval is empty. It does not. It returns the same key again, so the
/// interval collapses onto itself. Keys that tie are ordered by the `id` half
/// of `(frac, id)` in yrs, so the result still sorts consistently — what is
/// lost is the ability to place a new block *between* the two tied ones, which
/// keeps collapsing until something else moves them apart.
#[test]
fn between_two_identical_keys_collapses_onto_them() {
    let start = key_at_start();
    let after = match key_after(&start) {
        Ok(k) => k,
        Err(e) => panic!("key_after on the start key failed: {e:?}"),
    };

    let from_one_device = match key_between(&start, &after) {
        Ok(k) => k,
        Err(e) => panic!("first split of the gap failed: {e:?}"),
    };
    let from_the_other = match key_between(&start, &after) {
        Ok(k) => k,
        Err(e) => panic!("second split of the same gap failed: {e:?}"),
    };
    assert_eq!(
        from_one_device, from_the_other,
        "splitting the same gap twice should give the same key; if it does not, \
         the tie this test is about cannot happen"
    );

    match key_between(&from_one_device, &from_the_other) {
        Err(_) => {}
        Ok(key) => {
            assert_eq!(
                key, from_one_device,
                "expected either an error or a key equal to both bounds, got \
                 {key:?} against {from_one_device:?}"
            );
        }
    }
}

/// A long run in one direction. The encoding grows as the words fill up, so
/// this is where a length-dependent mismatch between string order and value
/// order would show itself.
#[test]
fn a_long_run_in_one_direction_stays_in_order() {
    let mut cursor = key_at_start();
    let mut history = vec![cursor.clone()];
    for step in 0..300 {
        cursor = match key_after(&cursor) {
            Ok(k) => k,
            Err(e) => panic!("the walk broke at step {step}, at {cursor:?}: {e:?}"),
        };
        history.push(cursor.clone());
    }
    for pair in history.windows(2) {
        assert_eq!(
            assert_both_orders_agree(&pair[0], &pair[1]),
            std::cmp::Ordering::Less,
            "the run is out of order at {pair:?}"
        );
    }
    let mut sorted = history.clone();
    sorted.sort();
    assert_eq!(
        sorted, history,
        "sorting the run as strings changed its order"
    );
}

/// Every generated key against every other, so keys of very different lengths
/// are compared, not just neighbours.
#[test]
fn every_generated_key_agrees_with_every_other() {
    let mut rng = Rng(0xdead_beef_0000_0007);
    let keys = grow_pool(&mut rng, 120);

    let mut sorted = keys.clone();
    sorted.sort();
    sorted.dedup();
    assert!(
        sorted.len() > 20,
        "only {} distinct keys were generated",
        sorted.len()
    );
    for i in 0..sorted.len() {
        for j in (i + 1)..sorted.len() {
            assert_both_orders_agree(&sorted[i], &sorted[j]);
        }
    }
}
