// Window-level input capture for the page input queue.
//
// While enabled (cmBridge.setInputCaptureEnabled(true)), every keystroke and
// pointerdown inside a registered editor becomes a "cm_input" window
// CustomEvent. Keydowns for whitelisted keys are swallowed
// (preventDefault + stopImmediatePropagation) so CodeMirror never sees them
// directly; the executor replays each one when its target block is ready.
//
// Android-only switch: cmBridge.setClaimReportedKeysEvenWhileComposing(true).
// Off by default, so web is unchanged and never turns it on. Android turns it
// on in cm.kt's onPageFinished, right before setInputCaptureEnabled(true):
// an IME burst can leave the browser marking an Enter keydown as composing,
// and the plain path skipped it and then prevented the native line break, so
// that Enter vanished. With the switch on:
// - a whitelisted key (Enter, Backspace, ...) is claimed even when the browser
//   says the keydown is composing (isComposing or keyCode 229), using e.key if
//   it is a reported key and otherwise the physical e.code; a printable letter
//   read as composing is still left to the IME;
// - the editor id falls back to the last editor a handler saw and that is
//   still in the document, when the event's target is not some other editable
//   element (focus in limbo during a split);
// - insertLineBreak / insertParagraph / a newline insertText are always
//   prevented, even while composing. If an Enter keydown was just claimed, the
//   line break is that Enter's native duplicate and is dropped (one credit,
//   cleared by the next keydown, keyup, other beforeinput or pointerdown); if
//   not, the Enter reached the page only as a line break, and is turned into a
//   key_press Enter. This is the only copy of an Enter whose keydown the
//   browser skipped as composing.
//
// Why this exists: fast typing plus Enter corrupts text because input arrives
// before the block or caret it applies to exists. The queue turns the storm
// into an ordered stream. This file is the capture half.
//
// Platform-neutral rules (Android mirrors this shape):
// - The editor holds the text. The executor is the only writer.
// - A block's content signal is a mirror of the editor; it is only pushed back
//   in when the editor did not move ahead.
// - An item applies to the target the queue has chosen, not to whatever is
//   focused when the item is finally applied.
//
// Composition is a different shape, and it is NOT captured here. A phone soft
// keyboard does not send h-e-l-l-o as five keydowns; it sends them as
// composition, and the letters land in the editor the way they always did.
//
// A composition cannot be read at `compositionend`: CodeMirror does not commit
// the composed text during that event, it schedules a flush (a microtask, or a
// delayed one on Chrome Android). A listener here would read the document as it
// was before the commit.
//
// So the composition report is emitted from editor.js's update listener, where
// the change carries `input.type.compose` and the document is already the
// composed text. It arrives through the same "cm_input" window event as
// everything else, as kind "editor_reported_text".
//
// That item is a REPORT from the editor, not a command to it: the text is
// already in the editor, so the executor brings the app's copy in line from it
// instead of inserting anything. Its opposite number is
// "reconcile_block_with_content", which carries the app's text into the editor.
//
// NOT captured: dead keys (no composition event, and they cannot be held),
// and undo/redo, paste, cut and select-all (native shortcuts out of the
// queue's scope).

let enabled = false;
let claimReportedKeysWhileComposing = false;
// One credit: an Enter keydown was claimed and its native default (the line
// break beforeinput) has not arrived yet. Event order decides, never a timer.
let enterClaimedAwaitingNativeDefault = false;
// Editor ids any capture handler has seen, most recent last. Used by the
// switch's id fallback when the event target is in DOM-focus limbo.
const lastSeenEditorIds = [];

const REPORTED_KEYS = new Set([
  "Enter",
  "Backspace",
  "Delete",
  "ArrowUp",
  "ArrowDown",
  "ArrowLeft",
  "ArrowRight",
  "Home",
  "End",
]);

// Single code point, no Ctrl/Meta. Ctrl+Alt together is AltGr on some layouts,
// so treat it as a printable character even though ctrlKey is set.
// True from compositionstart until compositionend. A soft keyboard can deliver
// the first characters of a word as ordinary keydowns BEFORE it announces
// composition, so `isComposing` alone is not enough: by the time the browser says
// "composition", those keys have already been claimed here and the IME then
// delivers the same letters again inside the composed text.
let composing = false;

function typedTextFor(e) {
  if (composing || e.isComposing || e.keyCode === 229) return null;
  if ([...e.key].length !== 1) return null;
  if (e.metaKey) return null;
  if (e.ctrlKey && !e.altKey) return null;
  // A soft keyboard's keydown has an empty `code`; a physical key always has one
  // ("KeyH", "Digit1", "Space"). Letters it is about to compose must be left to
  // the IME, because they cannot be held and replayed. This is what keeps a
  // phone's letters native while Enter and Backspace — which carry real codes —
  // still go through the queue.
  if (!e.code) return null;
  return e.key;
}

function editorIdFor(target) {
  if (!(target instanceof Element)) return null;
  const el = target.closest("[data-cm-editor-id]");
  return el ? el.getAttribute("data-cm-editor-id") : null;
}

// Editor ids any capture handler has resolved, most recent last. Only read by
// the switch's fallback, when the event target is in DOM-focus limbo during a
// split (focus landed on body, not in any block's editor).
function rememberEditorId(id) {
  if (!id) return;
  const i = lastSeenEditorIds.indexOf(id);
  if (i >= 0) lastSeenEditorIds.splice(i, 1);
  lastSeenEditorIds.push(id);
  if (lastSeenEditorIds.length > 20) lastSeenEditorIds.shift();
}

// True when the target is some other editable thing (an input, a textarea, or
// a contenteditable that is not one of our editors' DOM). The fallback must
// not steal that element's keys.
function isAnotherEditableTarget(target) {
  if (!(target instanceof Element)) return false;
  if (target.closest("input, textarea, select")) return true;
  const editable = target.closest("[contenteditable]");
  if (!editable) return false;
  const value = editable.getAttribute("contenteditable");
  return value !== "false";
}

function editorIsStillInDocument(id) {
  const els = document.querySelectorAll("[data-cm-editor-id]");
  for (let i = 0; i < els.length; i++) {
    if (els[i].getAttribute("data-cm-editor-id") === id) return true;
  }
  return false;
}

// The target's editor id. With the switch on and no id on the target, falls
// back to the last editor a handler saw that is still in the document.
function resolveEditorId(target) {
  const direct = editorIdFor(target);
  if (direct) {
    rememberEditorId(direct);
    return direct;
  }
  if (!claimReportedKeysWhileComposing) return null;
  if (isAnotherEditableTarget(target)) return null;
  for (let i = lastSeenEditorIds.length - 1; i >= 0; i--) {
    if (editorIsStillInDocument(lastSeenEditorIds[i])) {
      return lastSeenEditorIds[i];
    }
  }
  return null;
}

// Physical e.code to the logical key, for keydowns whose e.key is unusable
// ("Process", "Unidentified", empty) or that the browser marks composing.
const CODE_TO_REPORTED_KEY = {
  Enter: "Enter",
  NumpadEnter: "Enter",
  Backspace: "Backspace",
  Delete: "Delete",
  ArrowUp: "ArrowUp",
  ArrowDown: "ArrowDown",
  ArrowLeft: "ArrowLeft",
  ArrowRight: "ArrowRight",
  Home: "Home",
  End: "End",
};

// A reported key from e.key, or from e.code when e.key is unusable or the
// keydown is composing. Null for anything not in REPORTED_KEYS (a letter
// read as composing stays with the IME).
function logicalReportedKeyFor(e) {
  if (REPORTED_KEYS.has(e.key)) return e.key;
  if (e.key === "Process" || e.key === "Unidentified" || !e.key || e.keyCode === 229) {
    return CODE_TO_REPORTED_KEY[e.code] || null;
  }
  return null;
}

function dispatchInput(detail) {
  window.dispatchEvent(
    new CustomEvent("cm_input", { detail: JSON.stringify(detail) })
  );
}

function onWindowKeydown(e) {
  if (!enabled) return;
  // Any keydown ends the loan of the credit: the next line break is not the
  // native default of an earlier claimed Enter.
  enterClaimedAwaitingNativeDefault = false;
  const id = resolveEditorId(e.target);
  const composingKey = e.isComposing || e.keyCode === 229;
  if (composingKey && !claimReportedKeysWhileComposing) return;
  if (!id) return;

  if (claimReportedKeysWhileComposing) {
    const logicalKey = logicalReportedKeyFor(e);
    if (logicalKey !== null) {
      // Claimed before the composing check: the browser saying the keydown is
      // composing must not lose an Enter/Backspace/... that we can replay.
      e.preventDefault();
      e.stopImmediatePropagation();
      if (logicalKey === "Enter") enterClaimedAwaitingNativeDefault = true;
      dispatchInput({
        kind: "key_press",
        id,
        key: logicalKey,
        shift: e.shiftKey,
        ctrl: e.ctrlKey,
        alt: e.altKey,
        meta: e.metaKey,
      });
      return;
    }
    // A printable letter read as composing stays with the IME, as before.
    if (composingKey) return;
  }

  const text = typedTextFor(e);
  if (text !== null) {
    e.preventDefault();
    e.stopImmediatePropagation();
    dispatchInput({ kind: "typed_text", id, text });
    return;
  }

  if (REPORTED_KEYS.has(e.key)) {
    e.preventDefault();
    e.stopImmediatePropagation();
    if (e.key === "Enter") enterClaimedAwaitingNativeDefault = true;
    dispatchInput({
      kind: "key_press",
      id,
      key: e.key,
      shift: e.shiftKey,
      ctrl: e.ctrlKey,
      alt: e.altKey,
      meta: e.metaKey,
    });
  }
}

function onWindowKeyup(e) {
  if (!enabled) return;
  enterClaimedAwaitingNativeDefault = false;
}

function onWindowPointerdown(e) {
  if (!enabled) return;
  enterClaimedAwaitingNativeDefault = false;
  const id = editorIdFor(e.target);
  if (!id) return;
  // Do NOT preventDefault: the browser's own mousedown focus/selection work
  // must finish before the executor looks at this block.
  dispatchInput({ kind: "pointer_down", id });
}

// Typed characters from a source that sends no usable keydown: `adb input text`
// (none at all) and a soft keyboard's non-composition path (an empty `code`).
// `typedTextFor` leaves those to the browser, so they were inserted natively the
// instant they arrived, racing the queue. A letter that lands while a split's
// caret placement is still in flight breaks the caret: the placement then puts
// it back in front of the letter (2026-12-13 device bug). Capturing here makes
// the queue the only writer of typed text.
//
// `e.isComposing` ONLY, never the module-level `composing` flag: that flag is
// sticky (a compositionstart with no matching end left it true for the rest of
// the burst, so half the letters logged composing=true), and gating on it would
// leave those letters native.
//
// Composition is never prevented: a real soft keyboard types through it and the
// editor's own `editor_reported_text` report keeps the app's copy in line.
// `insertLineBreak` is prevented too, see below.
function onWindowBeforeinput(e) {
  if (!enabled) return;
  const id = resolveEditorId(e.target);
  if (claimReportedKeysWhileComposing) {
    const isNewline =
      e.inputType === "insertLineBreak" ||
      e.inputType === "insertParagraph" ||
      (e.inputType === "insertText" && typeof e.data === "string" && e.data.indexOf("\n") >= 0);
    if (isNewline) {
      // Always prevented, composing or not: a native newline is never the
      // queue's. Either it is the default of an Enter keydown just claimed
      // (the credit says so, and this is its duplicate), or the Enter reached
      // the page ONLY as a line break (its keydown was unreadable) and this is
      // the one and only copy: turn it into a key_press Enter.
      e.preventDefault();
      e.stopPropagation();
      if (enterClaimedAwaitingNativeDefault) {
        enterClaimedAwaitingNativeDefault = false;
        return;
      }
      if (id) {
        dispatchInput({
          kind: "key_press",
          id,
          key: "Enter",
          shift: false,
          ctrl: false,
          alt: false,
          meta: false,
        });
      }
      return;
    }
    enterClaimedAwaitingNativeDefault = false;
  }
  if (e.isComposing) return;
  // The browser's own newline for an Enter keydown that `onWindowKeydown` did
  // not claim (it skips keydowns it reads as composing). Left native it lands in
  // the editor outside the queue, and a newline inside a block moves where the
  // next Enter splits, so the letter after it goes to a block that already holds
  // one (2026-12-13 device bug: bodies "dd" and "\nd"). Enter's real split comes
  // from the key path, so this default is a duplicate. Leave it alone while a
  // composition is in progress: that newline is the IME's, not ours.
  if (e.inputType === "insertLineBreak") {
    e.preventDefault();
    e.stopPropagation();
    return;
  }
  if (e.inputType !== "insertText") return;
  if (!e.data) return;
  if (!id) return;
  e.preventDefault();
  // CodeMirror handles beforeinput on its own contenteditable. Capture runs
  // first, so without this the event still reaches it and the letter would be
  // inserted twice — once by CM, once by the executor.
  e.stopPropagation();
  dispatchInput({ kind: "typed_text", id, text: e.data });
}

let attached = false;
export function attachInputCapture() {
  if (attached) return;
  attached = true;
  window.addEventListener("keydown", onWindowKeydown, true);
  window.addEventListener("keyup", onWindowKeyup, true);
  window.addEventListener("pointerdown", onWindowPointerdown, true);
  window.addEventListener("beforeinput", onWindowBeforeinput, true);
  window.addEventListener("compositionstart", () => { composing = true; }, true);
  window.addEventListener("compositionend", () => { composing = false; }, true);
}

// Emitted by editor.js's update listener when a change carries
// input.type.compose. Kept here so there is one place that knows the shape of
// a "cm_input" event.
export function dispatchEditorReportedText(id, text, caret) {
  if (!enabled) return;
  dispatchInput({ kind: "editor_reported_text", id, text, caret });
}

export function setInputCaptureEnabled(value) {
  enabled = !!value;
}

// Android-only switch, off by default so web is unchanged. See the header
// comment: claim reported keys even while the browser says composing,
// fall back to the last editor id, and turn an orphan line break into Enter.
export function setClaimReportedKeysEvenWhileComposing(value) {
  claimReportedKeysWhileComposing = !!value;
  if (!claimReportedKeysWhileComposing) enterClaimedAwaitingNativeDefault = false;
}

export function inputCaptureIsEnabled() {
  return enabled;
}