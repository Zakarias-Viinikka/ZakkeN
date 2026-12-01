// Thin wrapper around CodeMirror 6. NO app logic here.
// Rust -> JS: window.cmBridge.<fn>(...)   (plain function calls)
// JS -> Rust: window CustomEvent "cm", detail = JSON string {id, kind, ...}.
//             Cancelable: if a Rust listener calls prevent_default(), emit() returns false.
// Event kinds: changes {changes, head}, key {...}, link_click {command, rest}, selection {head}.
import { Annotation, Compartment, EditorState, Prec, Transaction } from "@codemirror/state";
import { EditorView, keymap, placeholder, runScopeHandlers } from "@codemirror/view";
import { defaultKeymap, history, historyKeymap } from "@codemirror/commands";
import { markdown } from "@codemirror/lang-markdown";
import { autocompletion, completionStatus } from "@codemirror/autocomplete";
import { plainTextareaTheme } from "./theme.js";
import {
  createMarkdownDecorationsExtension,
  setTitlesEffect,
  titlesField,
} from "./decorations.js";
import { wikilinkCompletionSource } from "./wikilink_complete.js";
import {
  attachInputCapture,
  inputCaptureIsEnabled,
  setInputCaptureEnabled as setCaptureEnabled,
} from "./input_capture.js";

attachInputCapture();

const editors = new Map();
const fromRust = Annotation.define();

function emit(id, kind, payload) {
  const detail = JSON.stringify({ id, kind, ...payload });
  return window.dispatchEvent(new CustomEvent("cm", { detail, cancelable: true }));
}

const isHigh = (c) => c >= 0xd800 && c <= 0xdbff;
const isLow = (c) => c >= 0xdc00 && c <= 0xdfff;

// Minimal common prefix/suffix in UTF-16 units, never splitting a surrogate pair.
function minimalDiff(a, b) {
  const minLen = Math.min(a.length, b.length);
  let prefix = 0;
  while (prefix < minLen && a.charCodeAt(prefix) === b.charCodeAt(prefix)) prefix++;
  if (prefix > 0 && isHigh(a.charCodeAt(prefix - 1))) prefix--;

  let suffix = 0;
  while (
    suffix < a.length - prefix &&
    suffix < b.length - prefix &&
    a.charCodeAt(a.length - 1 - suffix) === b.charCodeAt(b.length - 1 - suffix)
  ) suffix++;
  if (suffix > 0) {
    if (isLow(a.charCodeAt(a.length - suffix)) || isLow(b.charCodeAt(b.length - suffix))) suffix--;
  }
  return { from: prefix, to: a.length - suffix, insert: b.slice(prefix, b.length - suffix) };
}

// Keys Rust wants to see. JS decides NOTHING: it reports and asks.
// (The autocomplete popup's own keymap runs before this one, so an open popup keeps its keys.)
//
// Once window-level capture is on (input_capture.js), the queue owns every key
// and this keymap returns before reporting: only one of the two may report a
// key, or it would be queued twice. Android never turns capture on, so Android
// still gets its key reports from here.
const REPORTED_KEYS = ["ArrowUp", "ArrowDown", "Enter", "Backspace", "Delete"];

function keyReporter(id) {
  return Prec.high(
    keymap.of(
      REPORTED_KEYS.map((key) => ({
        key,
        run(view) {
          // While window-level capture is on, the queue owns every key; this
          // keymap must not also report, or a key would be queued twice.
          if (inputCaptureIsEnabled()) return false;
          const sel = view.state.selection;
          const proceed = emit(id, "key", {
            key,
            anchor: sel.main.anchor,
            head: sel.main.head,
            docLen: view.state.doc.length,
            ranges: sel.ranges.length,
          });
          return !proceed; // Rust called preventDefault() => consumed
        },
      }))
    )
  );
}

window.cmBridge = {
  createEditor(id, container, initialText, titlesJson) {
    if (editors.has(id)) window.cmBridge.destroy(id);

    const titles = titlesJson ? JSON.parse(titlesJson) : {};
    const editableCompartment = new Compartment();
    const placeholderCompartment = new Compartment();

    const updateListener = EditorView.updateListener.of((update) => {
      // Where the caret is, but only while the user is really in this editor. Rust-pushed
      // text in unfocused blocks must not count. focusChanged covers "Rust set the selection,
      // then focused the editor".
      if ((update.selectionSet || update.docChanged || update.focusChanged) && update.view.hasFocus) {
        emit(id, "selection", { head: update.state.selection.main.head });
      }
      if (!update.docChanged) return;
      // Changes that Rust itself pushed in are not user edits: no echo.
      if (update.transactions.some((tr) => tr.annotation(fromRust) === true)) return;
      // from/to are UTF-16 offsets in the OLD document.
      const changes = [];
      update.changes.iterChanges((fromA, toA, _fromB, _toB, inserted) => {
        changes.push({ from: fromA, to: toA, insert: inserted.toString() });
      });
      emit(id, "changes", { changes, head: update.state.selection.main.head });
    });

    const view = new EditorView({
      state: EditorState.create({
        doc: initialText || "",
        extensions: [
          plainTextareaTheme,
          EditorView.lineWrapping,
          editableCompartment.of([
            EditorView.editable.of(true),
            EditorState.readOnly.of(false),
          ]),
          placeholderCompartment.of([]),
          keyReporter(id),
          history(),
          keymap.of([...defaultKeymap, ...historyKeymap]),
          markdown(),
          titlesField.init(() => titles),
          createMarkdownDecorationsExtension((command, rest) => {
            emit(id, "link_click", { command, rest });
          }),
          autocompletion({ override: [wikilinkCompletionSource] }),
          updateListener,
        ],
      }),
      parent: container,
    });
    view.dom.dataset.cmEditorId = id;
    editors.set(id, { view, editableCompartment, placeholderCompartment });
  },

  // Replace the document with newText using ONE minimal change, so CM keeps the caret.
  // TEMPORARY (echorace hunt): returns what it did so the Kotlin side can log
  // the document and selection before/after. Drop the return once the race is
  // fixed and understood.
  setText(id, newText) {
    const rec = editors.get(id);
    if (!rec) return "no-editor";
    const oldText = rec.view.state.doc.toString();
    if (oldText === newText) return "same";
    const selBefore = rec.view.state.selection.main;
    rec.view.dispatch({
      changes: minimalDiff(oldText, newText),
      annotations: [
        fromRust.of(true),
        Transaction.remote.of(true),
        Transaction.addToHistory.of(false),
      ],
    });
    const selAfter = rec.view.state.selection.main;
    return JSON.stringify({
      from: oldText,
      to: newText,
      selBefore: [selBefore.anchor, selBefore.head],
      selAfter: [selAfter.anchor, selAfter.head],
    });
  },

  getText(id) {
    const rec = editors.get(id);
    return rec ? rec.view.state.doc.toString() : "";
  },

  getSelection(id) {
    const rec = editors.get(id);
    if (!rec) return [0, 0];
    const m = rec.view.state.selection.main;
    return [m.anchor, m.head];
  },

  setSelection(id, anchor, head) {
    const rec = editors.get(id);
    if (!rec) return;
    const len = rec.view.state.doc.length;
    const clamp = (n) => Math.max(0, Math.min(n, len));
    rec.view.dispatch({
      selection: { anchor: clamp(anchor), head: clamp(head) },
      scrollIntoView: true,
    });
  },

  focus(id, edge) {
    const rec = editors.get(id);
    if (!rec) return;
    const pos = edge === "start" ? 0 : rec.view.state.doc.length;
    rec.view.dispatch({ selection: { anchor: pos, head: pos } });
    rec.view.focus();
  },

  // Focus the editor without touching the selection (the caret owner sets it first).
  focusKeepCaret(id) {
    const rec = editors.get(id);
    if (!rec) return;
    rec.view.focus();
  },

  setEditable(id, editable) {
    const rec = editors.get(id);
    if (!rec) return;
    rec.view.dispatch({
      effects: rec.editableCompartment.reconfigure([
        EditorView.editable.of(!!editable),
        EditorState.readOnly.of(!editable),
      ]),
    });
  },

  setPlaceholder(id, text) {
    const rec = editors.get(id);
    if (!rec) return;
    rec.view.dispatch({
      effects: rec.placeholderCompartment.reconfigure(text ? placeholder(text) : []),
    });
  },

  setTitles(id, titlesJson) {
    const rec = editors.get(id);
    if (!rec) return;
    rec.view.dispatch({
      effects: setTitlesEffect.of(titlesJson ? JSON.parse(titlesJson) : {}),
    });
  },

  setInputCaptureEnabled(value) {
    setCaptureEnabled(!!value);
  },

  getSnapshot(id) {
    const rec = editors.get(id);
    if (!rec) return [0, 0, 0, 1];
    const sel = rec.view.state.selection;
    return [sel.main.anchor, sel.main.head, rec.view.state.doc.length, sel.ranges.length];
  },

  insertTextAtSelection(id, text) {
    const rec = editors.get(id);
    if (!rec) return;
    const str = String(text == null ? "" : text);
    const sel = rec.view.state.selection;
    rec.view.dispatch({
      changes: { from: sel.main.from, to: sel.main.to, insert: str },
      selection: { anchor: sel.main.from + str.length },
      userEvent: "input.type",
      scrollIntoView: true,
    });
  },

  replayKeyToCm(id, key, shift, ctrl, alt, meta) {
    const rec = editors.get(id);
    if (!rec) return false;
    const event = new KeyboardEvent("keydown", {
      key,
      shiftKey: !!shift,
      ctrlKey: !!ctrl,
      altKey: !!alt,
      metaKey: !!meta,
      bubbles: true,
      cancelable: true,
    });
    try {
      return runScopeHandlers(rec.view, event, "editor");
    } catch (e) {
      return false;
    }
  },

  completionOpen(id) {
    const rec = editors.get(id);
    if (!rec) return false;
    const status = completionStatus(rec.view.state);
    return !!status && status.state === "active";
  },

  // ---- test-driving hooks ----------------------------------------------
  // Used by the Android debug action runner (e2e_android_tests). Every one of
  // these produces an ordinary CM transaction WITHOUT the fromRust annotation,
  // so the updateListener above emits "changes" exactly as real typing does.

  userType(id, text) {
    const rec = editors.get(id);
    if (!rec) return 0;
    const view = rec.view;
    let count = 0;
    for (const ch of Array.from(String(text == null ? "" : text))) {
      const sel = view.state.selection.main;
      view.dispatch({
        changes: { from: sel.from, to: sel.to, insert: ch },
        selection: { anchor: sel.from + ch.length },
        userEvent: "input.type",
        scrollIntoView: true,
      });
      count++;
    }
    return count;
  },

  userKey(id, key) {
    const rec = editors.get(id);
    if (!rec) return false;
    const event = new KeyboardEvent("keydown", {
      key,
      bubbles: true,
      cancelable: true,
    });
    try {
      return runScopeHandlers(rec.view, event, "editor");
    } catch (e) {
      return false;
    }
  },

  userClear(id) {
    const rec = editors.get(id);
    if (!rec) return false;
    const len = rec.view.state.doc.length;
    if (len === 0) return false;
    rec.view.dispatch({
      changes: { from: 0, to: len, insert: "" },
      selection: { anchor: 0 },
      userEvent: "input.delete",
    });
    return true;
  },

  hasFocus(id) {
    const rec = editors.get(id);
    return !!(rec && rec.view.hasFocus);
  },

  destroy(id) {
    const rec = editors.get(id);
    if (!rec) return;
    rec.view.destroy();
    editors.delete(id);
  },
};
