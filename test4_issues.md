# test_004 intermittent failure (marker badges missing on Eggs)

Status: not fixed. Cause partly understood. Date: 2026-12-19.

## Symptom

android_e2e test_004 (test_copy_puts_the_selected_span_on_the_clipboard and
test_delete_removes_the_selected_span_across_two_blocks) sometimes fails:
the Eggs block never draws its marker badge or highlight. Milk (the other
marked block) always draws its badge. The failure is intermittent, run to
run, with the same APK.

## What is established

- The marker state is right: marker1 at Milk pos 2, marker2 at Eggs pos 2,
  has_selection true.
- Cm.setMarkers is called for Eggs with the right JSON. hasView and ready are
  true, no JS error is thrown, yet the Eggs DOM stays bare 300 and 600 ms
  later (probe logs).
- In failing runs the logcat shows Gboard attaching to the WebView soon
  after the page opens and a composition starting on the focused block
  (compositionstart, empty data).
- CM6 does not redraw decorations inside a text node that is in an active
  composition. Eggs never receives a keystroke in test_004, so a composition
  started on Eggs never ends there.
- Human watched the emulator during a failure: caret visible in Milk, not
  visible in Eggs, even though Cm.getSelection(eggs) is (2,2) and the
  editor reports hasFocus true.
- By hand in the real app it works (human confirmed).
- In a passing run Gboard still attaches: onStartInput lines are present
  (3 to 10 per test run in the 4 green runs of 2026-12-19), but
  compositionstart count is zero. The flipper is the composition starting,
  not the IME attaching.

## Trigger

- The keyboard comes up when the page opens and the WebView takes focus,
  not from focus_block.
- Logcat order on a fresh page (seen in test_003, passing): PageInputExecutor
  "caret placement block=..." then, about 10 ms later, Gboard
  onStartInput(WebEditText).
- The fresh-page caret placement ends in EditorHandle.requestAndroidFocus,
  which calls requestFocusFromTouch. That asks the IMM to show soft input.
- Whether the IMM actually shows and starts a composition depends on
  window-focus timing and leftover Gboard state (not isolated further).
  show_ime_with_hard_keyboard=1 permits the soft keyboard even though the
  AVD reports no hard keyboard, so nothing suppresses it.

## Emulator state (e2e_x86, emulator-5554)

- config.ini: hw.keyboard=no, hw.mainKeys=no.
- settings secure show_ime_with_hard_keyboard = 1, nothing sets it.
- default_input_method = com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME.

## Tried and failed (do not retry)

- Delays before caret placement or before pushing markers.
- Reordering selection and focus in focus_block (setSelection before focus,
  or focusKeepCaret before setSelection). The "focus first" variant left
  Eggs never taking focus at all: focus_block answered not_ready
  viewFocused=false cmFocused=false windowHasFocus=true. A run of that build
  passed, which looked like a fix, but it was the flip; build reverted.
- clearFocus plus hideSoftInputFromWindow in place_marker, then waiting for
  Cm.hasFocus to go false before pushing the marker.
- Dropping requestFocusFromTouch from focus_block.
- Dropping requestFocus as well.

## Planned fix (not done)

Test and emulator setup only, no app-code change:

- New module android_e2e/tester/support/android/ime.py with suppress() and
  restore(), called from the session AndroidApp fixture.
- suppress: read old value of settings secure
  show_ime_with_hard_keyboard (may be "null"), set it to 0, force-stop the
  default IME package and the app once so no input view is left.
- restore on AndroidApp.stop: put the old value back, delete the setting if
  it was null.
- Verify empirically: open a page, grep the artifact logcat for showSoftInput,
  onStartInput, compositionstart; must be zero.
- Fallback ladder if IME lines still appear:
  1. Set hw.keyboard=yes in ~/.android/avd/e2e_x86.avd/config.ini, restart
     the emulator, re-verify.
  2. adb shell ime disable for the default IME during the session, re-enable
     in restore. Confirm adb shell input text still types (test_003).
  3. Last resort, test only: send one ESC keyevent (input keyevent 111) from
     focus_block after focus is confirmed, to force compositionend.
- input text and input keyevent inject below the IME, so test_003 and
  test_010 are expected to be unaffected.

## Not known yet

- Experiment (b), causality in production: whether the composition is the
  only cause and whether a marker pushed during composition is merely
  delayed or lost after compositionend. Not run. If a pushed marker is lost
  even after compositionend, that is a production concern and needs a
  decision before touching app code.
- Why the composition starts on some runs and not others.

## Probe code still in the tree (remove when done)

- android_app app/src/main/java/z/zndroid/markdown_conversion/cm.kt: E2EMARK
  composition/focus listener probe in attachHost.onPageFinished, the setMarkers
  probe IIFE, its Log.i, and the dead setMarkersOldProbe.
- EditableBlock.kt: E2EMarkers Log.i in the marker-overlay effect.
- E2eActionRunner.kt: temporary comments around place_marker and focus_block;
  place_marker's WebView.blur/hide code is e2e-only and part of the hunt.
- Keep: E2EChanges logs (test_003/test_010 parse them), and the reset-world
  changes in ReceiveLoop.kt, Recovery.kt, MainActivity, world.py.

## Other tests

- Only test_004 reads marker_decorations (the DOM badge/highlight counts).
- test_017 also calls place_marker, but its assertions are on marker_state and
  group_state (computed from Compose state, not the DOM), so a composition
  blocking decorations should not fail it. It does go through the same
  place_marker, including the clearFocus/hideSoftInput hunt code.
- test_003 and test_010 type with adb shell input text / keyevent, which
  injects below the IME; they passed in runs where test_004 failed.
- Earlier multi-test runs: test_016-020 errored in clean_world after a live
  ResetWorld (web stuck in Lonewolf) - the out-of-scope item below.

## Related but out of scope

- After a live ResetWorld the web client gets stuck in Lonewolf ("out of
  sync with server: the world was reset"), causing test_016-020 clean_world
  fixture errors. Suspected race between socket close, reconnect/login and
  the wipe-and-reload handler.
- Run: cd android_e2e && HEADLESS=1 E2E_SKIP_ANDROID_INSTALL=1
  ./local_cargo.sh run -- -k "test_004 or test_003 or test_010 or test_017".
  Install: android_app/install_on_emulator.sh.