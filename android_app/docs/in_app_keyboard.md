# In-app block keyboard

Status: BUILT 2026-12-24. This doc says what the code does. The spec it was
built from is folded into it, so there is no separate spec.

An in-app Compose keyboard replaces the Android system IME for the block
editor. It feeds the page input queue directly. Every other text field (New
Page popup, Edit Page menu, special menu search, Link to Existing/New Page,
Search) keeps the system keyboard.

The reason is control: every user intent, a key press and a tap alike, becomes
a queue item before anything happens to the editor, so the system IME's
assumptions (focus, composition, its own caret and selection) are not fought.

---

## The keyboard panel

Lives in `app/src/main/java/z/zndroid/keyboard/` (Compose, no WebView, copied
from the spike `~/ProgStuff/zakken_spikes/custom_keyboard`).

- `KeyboardInput.kt`: `KeyboardInput` (TypedText, KeyPress), `PressedKey`
  (Enter, Backspace, Delete; no arrows), and `sendKeyboardInput(blockId,
  input)`, the one door from a key to the queue. A finger on the panel and the
  e2e `type`/`key` steps both call it.
- `Keyboard.kt` / `KeyboardState.kt` / `KeyboardLayouts.kt` / `KeyIcons.kt`:
  the panel. QWERTY letters per language (English, Swedish with aao after p,
  oo/aa after l, as Gboard places them), a ?123 page and a =/< page, a long
  space bar with no text, Backspace that repeats while held, Shift (tap = one
  upper case letter, double tap = caps lock), a language key that cycles the
  favourites. Long-press a key opens its special-character popup. Keys commit
  on release, or earlier when the next key goes down.
- `LanguageSettings.kt`: favourites + default, persisted in `key_value_storage`
  under `keyboard_languages` (comma-separated codes) and
  `keyboard_default_language` (a code). The default is the language the
  keyboard opens with and the first the language key cycles to. Default when
  nothing is stored: both languages, English default. The Settings page (cog
  -> `SettingsPage`, "keyboard" section, `KeyboardLanguageSection`) has
  Favourite on/off and Make default per language.

The panel is placed at the bottom of `ViewPage` in a Column whose top part is
the WebView, so the page shrinks above it (there is no `imePadding()` on the
editor any more). It is shown exactly when `ReceivingInput.isVisible`.

---

## ReceivingInput: one flag

`complex_state/page_input_queue/ReceivingInput.kt` is Compose state: `current()`
(the block, or null), `isVisible` (`current() != null`), `turnOn(blockId)`,
`turnOff()`. It decides both which block the keyboard feeds and whether the
panel is shown.

- A tap on a block turns it on for that block. A tap on the block it is
  already on toggles it off. A tap on another block moves it there and keeps
  it on. A tap outside every block turns it off.
- A structural caret placement (`PlaceCaret`; split, merge, arrows, fresh-page
  focus) turns it on for its block.
- Hold and drag never change it.
- Back hides the keyboard first (`turnOff`), a second Back leaves the page.
- The tap event itself (cm.kt) toggles it at once; the queue item only places
  the caret.

---

## Touch, caret and selection are app-owned

The CM editors on Android are created NOT editable (`cmBridge.createEditor(...,
true)` in editor_host.html): `EditorView.editable.of(false)`, readOnly stays
false so `replayKeyToCm` still runs key handlers. Nothing is ever focused; the
WebView has no system IME attached (plain `WebView` in `PageEditorHost`), and
`.zk-editor` CSS sets `user-select: none` and hides CM's own caret and drop
cursor. For app-owned editors `editor.js` also installs an `EditorView.
domEventHandlers` mousedown that `preventDefault`s and returns true: otherwise
CM still moves its selection and takes DOM focus on a touch (a double tap in a
second block moved the caret there, test_019). The event still bubbles, so the
click classifier and scrolling work. `input_capture.js` is never enabled on
Android (no `setInputCaptureEnabled`; the shared JS file is unchanged and web
still uses it).

Taps (editor_host.html's click classifier, the one place that decides):

- A touch is a click when primary, within 12 px, lifts within 500 ms. Click on
  an editor is reported 300 ms after lift (`DOUBLE_TAP_WINDOW_MS`); a touch in
  that window cancels it, so a double tap (Compose `interceptDoubleTap` opens
  the special menu) reports nothing and changes no caret or keyboard state.
- A click on an editor reports `tap {id, offset}`: offset is
  `cmBridge.posAtCoords(id, x, y)` (CodeMirror's own answer). cm.kt marks the
  block as the focused one (`Cm.markFocused`, the focused handler: the editors
  are never DOM-focused, so this is what the special menu's markers and link
  insertion read), toggles `ReceivingInput` and pushes
  `UserPointedAtEditor(id, CaretPlace.At(offset))`. `focus_block` also calls
  `Cm.markFocused`.
- A click outside every block reports `tap_outside`: cm.kt turns
  `ReceivingInput` off.
- A click on a block's controls (:: handle, group toggle, bubble) or padding
  reports nothing.

The queue: a tap is ONE item carrying the caret place (a separate PlaceCaret
could jump ahead of queued typing). `ApplyUserPointedAtEditor.kt` sets the
current target and calls `handle.placeCaretAtomically(caret)`; it does not
touch `ReceivingInput` and does not focus anything.

The app caret is a CM decoration (`markdown_js/src/decorations.js`: field
`appCaretField` + `createAppCaretExtension`, with `setAppOwnedCaretEffect`).
`cmBridge.setAppOwnedInput(id, on)` turns it on for the receiving block only
(`ViewPage` watches `ReceivingInput.current()` and flips the old/new block);
the caret widget `.cm-app-caret` sits at the selection head and blinks via CSS
in editor_host.html. The selection mark `.cm-app-selection` (from `anchor` to
`head`) is drawn for every editor whenever the range is non-empty, independent
of the caret.

Long press (editor_host.html): a finger still on an editor for 500 ms
(`LONG_PRESS_MS`) selects the word at that offset (`cmBridge.wordAt`), sets it
as the CM selection and reports `long_press {id, from, to}`. Moving beyond the
click slop cancels it; that is a drag (the page scrolls) and selects nothing.
`SelectionPopup` (Compose state) then shows `SelectionActionBar` at the top
of the page with Copy, Cut, Select all:

- Copy reads the block's text and copies `[from, to)`.
- Cut copies and pushes a `Delete` key press (CM deletes the selection) and
  hides the popup.
- Select all sets the CM selection to the whole block and updates the popup.
- Any tap (`tap`, `tap outside`) hides the popup. No drag handles.

`cmBridge.posAtCoords(id, x, y)` and `cmBridge.wordAt(id, pos)` are in
editor.js; `Cm.posAtCoords` is the suspending Kotlin wrapper (in
`cm_bridge_reads_that_suspend_for_an_answer.kt`).

---

## What is gone

- `ImeGatedWebView.kt` (deleted): the focusable toggle, input connection,
  VISIBLE_PASSWORD input type, restartInput, show/hide calls.
- `ViewPage`'s `WindowInsets.ime` watcher and `keyboardController.hide()`
  calls; the tap-outside sink (`Cm.tapOutsideSink`).
- `EditorHandle.requestAndroidFocus` / `dropAndroidFocus` and the
  `placeCaretInBlockOnceItsEditorIsReady` focus dance (CM focus, Android
  focus, CM focus). It keeps `ReceivingInput.turnOn(blockId)` and scroll.
- `MakeEditorNonEditableWhileLockedOrHidden`'s call in `EditableBlock` (the
  editor is created non-editable and stays so; the function is still in
  `editor_effects_for_one_block.kt` but unused).
- `Cm.setInputCaptureEnabled(true)` in `MainApplication` and cm.kt's
  `onPageFinished`. `RawInput.PointerDown` no longer reaches the queue
  (EditableBlock logs and drops it; it cannot arrive with capture off).
- `EditorReportedText` stays in the queue item set; nothing produces it.
- The `cm_input` double-tap guard in editor_host.html is still there but inert
  (no `cm_input` events with capture off).

---

## Tests and debug hooks

- `keyboard_up` on the debug bus: `{"up": ReceivingInput.isVisible, "block":
  current or null}`. `test_021_keyboard_on_click.py` is rewritten against it:
  tap raises, tap on the same block closes, hold/drag never change it, drag
  with it up keeps it up.
- `run_steps` `type`/`key` call `sendKeyboardInput`. `key` takes a
  `PressedKey` name (Enter, Backspace, Delete).
- `focus_block` pushes `pushUserPointedAtEditor(blockId, CaretPlace.At(offset))`,
  calls `ReceivingInput.turnOn(blockId)`, then waits on `awaitQueueDrained`.
- `awaitQueueDrained(blockId, budget)` pushes `pushMarkerAndReturnItsSeq` (a
  no-op `QueuedInput.Marker`) and waits for `seqOfTheLastAppliedItem` (an
  AtomicLong in `page_input_executor/`) to reach it, then reads `Cm.getText`.
- `tap` in `E2eTapAndMenuCommands` waits 450 ms (past the classifier's 300 ms
  double-tap window) and then for the queue before reading the selection back;
  `double_tap` waits 400 ms and reports nothing from the classifier. `hold`,
  `drag`, `receiving_input` are unchanged.

Status of the suite at hand-off (2026-12-24, emulator-5554): test_003, test_010,
test_019, test_021 pass; test_004 passes alone and after test_003; a full run
had one flaky setup error (an `adb` broadcast timing out after 2 s) and one
flaky `test_017_groups` "did not settle" that did not reproduce. Not verified
on a phone; the keyboard has not been checked by hand on the emulator either.

---

## Files

- `app/src/main/java/z/zndroid/keyboard/` (KeyboardInput, Keyboard,
  KeyboardState, KeyboardLayouts, KeyIcons, LanguageSettings)
- `MainPages/ViewPage/ViewPage.kt` (panel, Back, app-caret flip,
  SelectionActionBar, keyboard language settings), `EditableBlock.kt`,
  `main_for_selection_actions.kt`, `SelectionActionBar.kt`
- `MainPages/SettingsPage.kt` (KeyboardLanguageSection)
- `markdown_conversion/cm.kt` (tap/tap_outside/long_press, setAppOwnedInput,
  posAtCoords), `PageEditorHost.kt` (plain WebView), `cm_bridge_reads_that_
  suspend_for_an_answer.kt`
- `complex_state/page_input_queue/`: `ReceivingInput.kt`, `QueuedInput.kt`,
  `PageInputQueueCallerHandle.kt`, `EditorHandle.kt`, `SelectionPopup.kt`
- `page_input_executor/`: `MainForApplyingQueuedPageInputInOrder.kt`
  (seqOfTheLastAppliedItem, Marker), `ApplyUserPointedAtEditor.kt`,
  `PlaceCaretInBlockOnceItsEditorIsReady.kt`
- `cqrs_state_synchronization/web_interface/markdown_js/src/editor.js`,
  `decorations.js`, `theme.js` (rebuilt to
  `assets/markdown_web_output/cm_bridge.js` by `rebuild_markdown.sh`),
  `assets/markdown_web_output/editor_host.html`
- `android_e2e/tester/tests/test_021_keyboard_on_click.py`
- `app/src/debug/java/z/zndroid/E2eReceiver.kt`, `E2eActionRunner.kt`,
  `e2e_actions/E2eEditorCommands.kt`

Related docs: `PAGE_INPUT_QUEUE_HANDOVER.md` (the queue and the 2026-12-24
keyboard section), `INVENTED_ON_ANDROID.md`. The spike is
`~/ProgStuff/zakken_spikes/custom_keyboard`.

Not relevant: sync, the server, the database, the batcher, the special
menu internals, vec_embed, everything outside the editor and Settings.