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
// NOT captured: IME composition and dead keys (they cannot be held and still
// land in the focused editor), and undo/redo, paste, cut and select-all (native
// shortcuts out of the queue's scope).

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
function typedTextFor(e) {
  if (e.isComposing || e.keyCode === 229) return null;
  if ([...e.key].length !== 1) return null;
  if (e.metaKey) return null;
  if (e.ctrlKey && !e.altKey) return null;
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

let attached = false;
export function attachInputCapture() {
  if (attached) return;
  attached = true;
  window.addEventListener("keydown", onWindowKeydown, true);
  window.addEventListener("pointerdown", onWindowPointerdown, true);
}

export function setInputCaptureEnabled(value) {
  enabled = !!value;
}

export function inputCaptureIsEnabled() {
  return enabled;
}
