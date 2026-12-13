// Window-level input capture for the page input queue.
//
// While enabled (cmBridge.setInputCaptureEnabled(true)), every keystroke and
// pointerdown inside a registered editor becomes a "cm_input" window
// CustomEvent. Keydowns for whitelisted keys are swallowed
// (preventDefault + stopImmediatePropagation) so CodeMirror never sees them
// directly; the executor replays each one when its target block is ready.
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

function dispatchInput(detail) {
  window.dispatchEvent(
    new CustomEvent("cm_input", { detail: JSON.stringify(detail) })
  );
}

function onWindowKeydown(e) {
  if (!enabled) return;
  if (e.isComposing || e.keyCode === 229) return;
  const id = editorIdFor(e.target);
  if (!id) return;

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

function onWindowPointerdown(e) {
  if (!enabled) return;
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
  const id = editorIdFor(e.target);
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

export function inputCaptureIsEnabled() {
  return enabled;
}
