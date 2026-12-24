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
  createAppCaretExtension,
  createMarkdownDecorationsExtension,
  markerStateField,
  setAppOwnedCaretEffect,
  setMarkerStateEffect,
  setTitlesEffect,
  titlesField,
} from "./decorations.js";
import { wikilinkCompletionSource } from "./wikilink_complete.js";
import {
  attachInputCapture,
  dispatchEditorReportedText,
  inputCaptureIsEnabled,
  setClaimReportedKeysEvenWhileComposing as setClaimComposingKeys,
  setInputCaptureEnabled as setCaptureEnabled,
} from "./input_capture.js";

attachInputCapture();

const editors = new Map();
const fromRust = Annotation.define();

// Give an editor's view DOM focus. Android focus is EditorHandle's business.
function takeFocus(id) {
  const rec = editors.get(id);
  if (!rec) {
    console.log(`cmfocus id=${id} no-editor`);
    return;
  }
  rec.view.focus();
}

// CodeMirror reports "active" | "pending" | null as a string; accept an object
// with `.state` too, which is what completionOpen below assumes.
function completionIsActive(state) {
  const status = completionStatus(state);
  if (!status) return false;
  return status === "active" || status.state === "active";
}

function emit(id, kind, payload) {
  const detail = JSON.stringify({ id, kind, ...payload });
  return window.dispatchEvent(new CustomEvent("cm", { detail, cancelable: true }));
}

// A physical key code for the synthetic events the e2e hooks dispatch.
// `input_capture.js` leaves a keydown with no `code` to the IME, because that is
// what a soft keyboard's letters look like — so a hook that wants to be captured
// has to look like a physical key.
function physicalCodeFor(key) {
  if (key === " ") return "Space";
  if (/^[a-zA-Z]$/.test(key)) return "Key" + key.toUpperCase();
  if (/^[0-9]$/.test(key)) return "Digit" + key;
  if (key === "Enter" || key === "Backspace" || key === "Delete" ||
      key === "Tab" || key === "Escape" || key === "Home" || key === "End") {
    return key;
  }
  if (key.startsWith("Arrow")) return key;
  // Punctuation and any other printable character. `input_capture.js` leaves a
  // keydown with no `code` to the IME, so a synthetic hook key without one is
  // dropped instead of typed. A physical keyboard always sends a code, and
  // this is what a `[`, `|` or `]` keypress made through the hooks needs.
  if ([...key].length === 1) return "Punctuation";
  return "";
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
// key, or it would be queued twice. Android turns capture on from cm.kt's
// onPageFinished, so Android reports through capture; this keymap is what web
// and any capture-off page still use.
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

// Android passes appOwned=true: the editor is never editable or focused (the
// app owns taps, caret and selection), draws its own caret as a decoration,
// and replayKeyToCm still runs the key handlers (readOnly stays false).
window.cmBridge = {
  createEditor(id, container, initialText, titlesJson, appOwned) {
    if (editors.has(id)) window.cmBridge.destroy(id);
    const app = !!appOwned;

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

      // A composed word (soft keyboard, IME) lands here and nowhere else: the
      // document is only the composed text once this update runs, not at
      // compositionend. Report it so the queue knows the editor moved.
      // The "changes" event below still fires, so the app's copy is updated
      // twice with the same text; the second write is a no-op.
      const composed = update.transactions.some((tr) =>
        tr.isUserEvent("input.type.compose")
      );
      if (composed && inputCaptureIsEnabled()) {
        dispatchEditorReportedText(
          id,
          update.state.doc.toString(),
          update.state.selection.main.head
        );
      }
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
            EditorView.editable.of(!app),
            EditorState.readOnly.of(false),
          ]),
          placeholderCompartment.of([]),
          keyReporter(id),
          history(),
          keymap.of([...defaultKeymap, ...historyKeymap]),
          markdown(),
          titlesField.init(() => titles),
          markerStateField.init(() => ({ positions: [], highlight: null })),
          createMarkdownDecorationsExtension((command, rest) => {
            emit(id, "link_click", { command, rest });
          }),
          autocompletion({ override: [wikilinkCompletionSource] }),
          updateListener,
          createAppCaretExtension(),
          // App-owned (Android): CM must not move its selection or take DOM
          // focus on a mousedown/touch; the app places the caret. The event
          // still bubbles to the document, so clicking and scrolling work.
          app
            ? EditorView.domEventHandlers({
                mousedown: (event) => {
                  event.preventDefault();
                  return true;
                },
              })
            : [],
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
    takeFocus(id);
  },

  // Focus the editor without touching the selection (the caret owner sets it first).
  focusKeepCaret(id) {
    takeFocus(id);
  },

  // Whether the editor's view reports focus right now: the document has focus
  // and the content DOM is the active element. CodeMirror's own answer, not
  // ours. Called by the page input executor on both clients (caret placement
  // and the pointerdown re-focus); `cm.rs` has declared it all along.
  hasFocus(id) {
    const rec = editors.get(id);
    return rec ? rec.view.hasFocus : false;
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

  // {positions: [{option, pos}], highlight: [from, to] | null}. Positions are
  // UTF-16 offsets in this editor's text, and this editor's text only: the
  // badge for a marker in another block is that block's business.
  setMarkers(id, markersJson) {
    const rec = editors.get(id);
    if (!rec) return;
    let value = { positions: [], highlight: null };
    if (markersJson) {
      try {
        value = JSON.parse(markersJson);
      } catch (e) {
        console.error("cmBridge.setMarkers: bad json", e, markersJson);
        return;
      }
    }
    rec.view.dispatch({ effects: setMarkerStateEffect.of(value) });
  },

  setInputCaptureEnabled(value) {
    setCaptureEnabled(!!value);
  },

  // Android-only: draw (or stop drawing) the app-owned caret in this editor.
  setAppOwnedInput(id, on) {
    const rec = editors.get(id);
    if (!rec) return;
    rec.view.dispatch({ effects: setAppOwnedCaretEffect.of(!!on) });
  },

  // The UTF-16 offset at a viewport point (client coordinates), or -1 when
  // there is no editor, no coords, or the point is outside the document.
  posAtCoords(id, x, y) {
    const rec = editors.get(id);
    if (!rec) return -1;
    let pos = null;
    try {
      pos = rec.view.posAtCoords({ x: Number(x), y: Number(y) });
    } catch (e) {
      pos = null;
    }
    return pos == null ? -1 : pos;
  },

  // The word at (or nearest) a UTF-16 offset: [from, to], or null when there is
  // no editor or no word there.
  wordAt(id, pos) {
    const rec = editors.get(id);
    if (!rec) return null;
    try {
      const len = rec.view.state.doc.length;
      const at = Math.max(0, Math.min(Number(pos) | 0, len));
      const word = rec.view.state.wordAt(at);
      return word ? [word.from, word.to] : null;
    } catch (e) {
      return null;
    }
  },

  // Android-only: claim reported keys (Enter, Backspace, ...) even when the
  // browser marks the keydown composing, fall back to the last editor id, and
  // turn a line break whose keydown was skipped into an Enter. Off by default;
  // cm.kt turns it on right before setInputCaptureEnabled(true).
  setClaimReportedKeysEvenWhileComposing(value) {
    setClaimComposingKeys(!!value);
  },

  getSnapshot(id) {
    const rec = editors.get(id);
    if (!rec) return [0, 0, 0, 1];
    const sel = rec.view.state.selection;
    return [sel.main.anchor, sel.main.head, rec.view.state.doc.length, sel.ranges.length];
  },

  // ONE atomic read of everything a key decision needs, from the same
  // EditorState: [anchor, head, docLen, ranges, completionActive, text].
  // Reading these in separate bridge calls lets native input (an IME letter, an
  // `adb input text`) land in between and the decision then mixes two documents.
  getFullSnapshot(id) {
    const rec = editors.get(id);
    if (!rec) return null;
    const state = rec.view.state;
    const sel = state.selection;
    return [
      sel.main.anchor,
      sel.main.head,
      state.doc.length,
      sel.ranges.length,
      completionIsActive(state),
      state.doc.toString(),
    ];
  },

  // Put the caret from the document as it is in THIS turn of JS, so a position
  // like "end" cannot be computed from a text read that later input outdated.
  // kind: "start" | "end" | "at". Returns [pos, anchor, head, docLen] after the
  // dispatch, or null when there is no such editor.
  placeCaret(id, kind, requested) {
    const rec = editors.get(id);
    if (!rec) return null;
    const len = rec.view.state.doc.length;
    let pos = 0;
    if (kind === "end") pos = len;
    else if (kind === "at") pos = Math.max(0, Math.min(Number(requested) || 0, len));
    rec.view.dispatch({
      selection: { anchor: pos, head: pos },
      scrollIntoView: true,
    });
    const m = rec.view.state.selection.main;
    return [pos, m.anchor, m.head, len];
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

  // One real keydown per code point, exactly like userKey. With window capture
  // on, input_capture.js swallows each one and the queue inserts it, so typing is
  // ordered against the structural keys that follow it. Dispatching CM
  // transactions directly, as this used to, put the characters in the editor
  // before a queued Enter had split the block they belong to — the harness was
  // measuring a path no person takes.
  userType(id, text) {
    const rec = editors.get(id);
    if (!rec) return 0;
    let count = 0;
    for (const ch of Array.from(String(text == null ? "" : text))) {
      const event = new KeyboardEvent("keydown", {
        key: ch,
        code: physicalCodeFor(ch),
        bubbles: true,
        cancelable: true,
      });
      rec.view.contentDOM.dispatchEvent(event);
      count++;
    }
    return count;
  },

  // Dispatch a real bubbling keydown on the editor's DOM instead of calling
  // runScopeHandlers directly. With window capture on, input_capture.js swallows
  // this at the window and the queue replays it, which is the path a person's key
  // takes. Calling runScopeHandlers before capture existed skipped all of that.
  userKey(id, key) {
    const rec = editors.get(id);
    if (!rec) return false;
    const event = new KeyboardEvent("keydown", {
      key,
      code: physicalCodeFor(key),
      bubbles: true,
      cancelable: true,
    });
    rec.view.contentDOM.dispatchEvent(event);
    return event.defaultPrevented;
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

  // How many marker decorations are actually in this editor's DOM: the badges
  // by number, and the highlight span. Read-only, and the only way a test that
  // cannot see the DOM (Android's, over a broadcast bus) can assert that the
  // badge and the highlight were drawn rather than merely computed. Web's own
  // tests read `.cm-marker-badge-1` and `.cm-marker-highlight` directly, so
  // this exists for parity, not for the web suite.
  markerDecorationCounts(id) {
    const rec = editors.get(id);
    if (!rec) return { badge1: 0, badge2: 0, highlight: 0 };
    const dom = rec.view.dom;
    return {
      badge1: dom.querySelectorAll(".cm-marker-badge-1").length,
      badge2: dom.querySelectorAll(".cm-marker-badge-2").length,
      highlight: dom.querySelectorAll(".cm-marker-highlight").length,
    };
  },

  // The text actually drawn inside this editor's `.cm-wikilink` spans, in DOM
  // order. Read-only, for tests that cannot see the DOM: a `[[PageNav|id]]`
  // link is supposed to show the page's title, so the label is the thing to
  // assert on.
  wikilinkLabels(id) {
    const rec = editors.get(id);
    if (!rec) return [];
    const spans = rec.view.dom.querySelectorAll(".cm-wikilink");
    const out = [];
    for (const span of spans) out.push(span.textContent);
    return out;
  },

  destroy(id) {
    const rec = editors.get(id);
    if (!rec) return;
    rec.view.destroy();
    editors.delete(id);
  },
};
