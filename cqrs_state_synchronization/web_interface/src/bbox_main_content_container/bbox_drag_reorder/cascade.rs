use super::layout::{GAP, LayoutBlock, Phase};

pub const ACCEL: f32 = 1500.0;
pub const MAX_V: f32 = 600.0;
pub const DT: f32 = 0.016;
/// How far the block above has to move away from its resting spacing before
/// the block below joins the cascade, in pixels. Gives the stack its ripple.
///
/// A literal on purpose. It used to be `GAP - CONTACT`, tying it to the
/// visual gap between blocks: GAP was 16, so the trigger was 13. Tightening
/// the gap to 2 on 2026-10-27 made the trigger -1, and since
/// `gap.abs() >= TRIGGER` can never be false for a finite gap, every waiting
/// block released on the next tick and the ripple was gone. Nothing in this
/// file changed, so nothing pointed at it. 13 is the value from when it
/// rippled; `should_release` measures from the current resting spacing, so
/// the trigger means the same at any GAP.
pub const TRIGGER: f32 = 13.0;

pub fn step(blocks: &mut [LayoutBlock]) -> bool {
    let mut did_work = false;

    for b in blocks.iter_mut() {
        if b.phase != Phase::Moving {
            continue;
        }
        did_work = true;
        let dir = (b.target_y - b.y).signum();
        b.vel = (b.vel + ACCEL * DT).min(MAX_V);
        b.y += dir * b.vel * DT;
        let reached = (dir > 0.0 && b.y >= b.target_y) || (dir < 0.0 && b.y <= b.target_y);
        if reached {
            b.y = b.target_y;
            b.vel = 0.0;
            b.phase = Phase::Idle;
        }
    }

    if !blocks.iter().any(|b| b.phase == Phase::Waiting) {
        return did_work;
    }

    let mut releases: Vec<(usize, f32)> = Vec::new();
    for b in blocks.iter() {
        if b.phase != Phase::Waiting {
            continue;
        }
        if should_release(b, blocks) {
            did_work = true;
            releases.push((b.internal_id, inherit_vel(b, blocks)));
        }
    }
    for (id, vel) in releases {
        if let Some(b) = blocks.iter_mut().find(|x| x.internal_id == id) {
            b.phase = Phase::Moving;
            b.vel = vel;
        }
    }

    did_work
}

pub fn release_pass(blocks: &mut [LayoutBlock]) {
    let mut releases: Vec<(usize, f32)> = Vec::new();
    for b in blocks.iter() {
        if b.phase != Phase::Waiting {
            continue;
        }
        if should_release(b, blocks) {
            releases.push((b.internal_id, inherit_vel(b, blocks)));
        }
    }
    for (id, vel) in releases {
        if let Some(b) = blocks.iter_mut().find(|x| x.internal_id == id) {
            b.phase = Phase::Moving;
            b.vel = vel;
        }
    }
}

fn should_release(b: &LayoutBlock, snapshot: &[LayoutBlock]) -> bool {
    match b.prev {
        None => true,
        Some(pid) => match snapshot.iter().find(|p| p.internal_id == pid) {
            None => true,
            Some(p) => {
                if p.phase == Phase::Idle {
                    true
                } else {
                    let gap = (b.y - (p.y + p.h)) - GAP;
                    gap.abs() >= TRIGGER
                }
            }
        },
    }
}

fn inherit_vel(b: &LayoutBlock, snapshot: &[LayoutBlock]) -> f32 {
    let Some(pid) = b.prev else {
        return 0.0;
    };
    let Some(p) = snapshot.iter().find(|p| p.internal_id == pid) else {
        return 0.0;
    };
    if p.phase != Phase::Moving {
        return 0.0;
    }
    let pdir = (p.target_y - p.y).signum();
    let bdir = (b.target_y - b.y).signum();
    if pdir == bdir && pdir != 0.0 {
        p.vel
    } else {
        0.0
    }
}
