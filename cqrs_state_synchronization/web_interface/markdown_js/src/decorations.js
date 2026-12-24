import { StateEffect, StateField } from "@codemirror/state";
import { Decoration, EditorView, ViewPlugin, WidgetType } from "@codemirror/view";
import { syntaxTree } from "@codemirror/language";
import { parseLinks } from "./link_parser.js";

// Android-only (the app draws its own caret and selection): when an editor has
// app-owned input on, a caret widget is drawn at the selection head and a mark
// over anchor..head, whichever editor it is in. Off for every editor by default
// so web is unchanged. cmBridge.setAppOwnedInput(id, true) turns it on for the
// one block the keyboard is receiving for; the editor is never editable or
// focused, so this is the only caret on screen.
export const setAppOwnedCaretEffect = StateEffect.define();

class AppCaretWidget extends WidgetType {
  eq(other) {
    return other instanceof AppCaretWidget;
  }

  toDOM() {
    const span = document.createElement("span");
    span.className = "cm-app-caret";
    return span;
  }

  ignoreEvent() {
    return true;
  }
}

function buildAppCaret(state, enabled) {
  const sel = state.selection.main;
  const len = state.doc.length;
  const decos = [];
  const from = Math.max(0, Math.min(Math.min(sel.anchor, sel.head), len));
  const to = Math.max(0, Math.min(Math.max(sel.anchor, sel.head), len));
  // A selection (word select from a long press, Select all) is always drawn:
  // nothing native draws one on Android, and it exists even with the caret off.
  if (from < to) {
    decos.push(Decoration.mark({ class: "cm-app-selection" }).range(from, to));
  }
  if (enabled) {
    const head = Math.max(0, Math.min(sel.head, len));
    decos.push(Decoration.widget({ widget: new AppCaretWidget(), side: 1 }).range(head));
  }
  return decos.length ? Decoration.set(decos, true) : Decoration.none;
}

/** {enabled: bool, decorations: DecorationSet} for one editor. */
export const appCaretField = StateField.define({
  create() {
    return { enabled: false, decorations: Decoration.none };
  },
  update(value, tr) {
    let enabled = value.enabled;
    let changed = false;
    for (const effect of tr.effects) {
      if (effect.is(setAppOwnedCaretEffect)) {
        enabled = !!effect.value;
        changed = true;
      }
    }
    if (changed || tr.docChanged || tr.selection) {
      return { enabled, decorations: buildAppCaret(tr.state, enabled) };
    }
    return value;
  },
});

/** The app-owned caret and selection marks. Inert until setAppOwnedCaretEffect. */
export function createAppCaretExtension() {
  return [
    appCaretField,
    EditorView.decorations.from(appCaretField, (value) => value.decorations),
  ];
}

export const setTitlesEffect = StateEffect.define();

export const titlesField = StateField.define({
  create() {
    return {};
  },
  update(value, tr) {
    for (const effect of tr.effects) {
      if (effect.is(setTitlesEffect)) {
        return effect.value || {};
      }
    }
    return value;
  },
});

// Markers and the selection between them, as Rust sees them. The editor draws
// them and nothing else: Rust is the single owner of where a marker is, so the
// positions here are never mapped through a change locally. A keystroke moves
// the marker in Rust, Rust pushes the new position back down, and this field is
// replaced wholesale. Mapping in both places would mean two opinions about
// where the marker went, which is how a badge ends up one character off.
export const setMarkerStateEffect = StateEffect.define();

export const markerStateField = StateField.define({
  create() {
    return { positions: [], highlight: null };
  },
  update(value, tr) {
    for (const effect of tr.effects) {
      if (effect.is(setMarkerStateEffect)) {
        return effect.value || { positions: [], highlight: null };
      }
    }
    return value;
  },
});

const ALLOWED_TREE_NODES = new Set([
  "ATXHeading1",
  "ATXHeading2",
  "ATXHeading3",
  "ATXHeading4",
  "ATXHeading5",
  "ATXHeading6",
  "HeaderMark",
  "StrongEmphasis",
  "Emphasis",
  "EmphasisMark",
  "InlineCode",
  "CodeMark",
]);

class WikiLinkWidget extends WidgetType {
  constructor(command, rest, label, onLinkClick) {
    super();
    this.command = command;
    this.rest = rest;
    this.label = label;
    this.onLinkClick = onLinkClick;
  }

  eq(other) {
    return (
      other instanceof WikiLinkWidget &&
      other.command === this.command &&
      other.rest === this.rest &&
      other.label === this.label
    );
  }

  toDOM() {
    const span = document.createElement("span");
    span.className = "cm-wikilink";
    span.textContent = this.label;
    span.title = `${this.command}: ${this.rest}`;

    // Prevent CodeMirror from moving caret/focus before click fires.
    span.addEventListener("mousedown", (e) => {
      e.preventDefault();
      e.stopPropagation();
    });
    span.addEventListener("click", (e) => {
      e.preventDefault();
      e.stopPropagation();
      if (this.onLinkClick) {
        this.onLinkClick(this.command, this.rest);
      }
    });
    return span;
  }

  ignoreEvent() {
    return true;
  }
}

class MarkerBadgeWidget extends WidgetType {
  constructor(option) {
    super();
    this.option = option;
  }

  eq(other) {
    return other instanceof MarkerBadgeWidget && other.option === this.option;
  }

  toDOM() {
    const span = document.createElement("span");
    span.className = `cm-marker-badge cm-marker-badge-${this.option}`;
    span.textContent = this.option;
    span.title = `Marker ${this.option}`;
    // A click on the badge must not move the caret or steal focus.
    span.addEventListener("mousedown", (e) => {
      e.preventDefault();
      e.stopPropagation();
    });
    return span;
  }

  ignoreEvent() {
    return true;
  }
}

function selectionTouches(ranges, from, to) {
  for (const r of ranges) {
    if (r.from <= to && r.to >= from) {
      return true;
    }
  }
  return false;
}

function insideAnyRange(from, to, ranges) {
  for (const r of ranges) {
    if (from >= r.from && to <= r.to) {
      return true;
    }
  }
  return false;
}

function overlapsAnyRange(from, to, ranges) {
  for (const r of ranges) {
    if (from < r.to && to > r.from) {
      return true;
    }
  }
  return false;
}

function buildDecorations(view, onLinkClick) {
  const { state } = view;
  const doc = state.doc;
  const raw = doc.toString();
  const selRanges = view.hasFocus ? state.selection.ranges : [];

  const links = parseLinks(raw);
  const decos = [];
  const atomicDecos = [];

  const titles = state.field(titlesField);
  const markerState = state.field(markerStateField);

  for (const link of links) {
    // PageNav links show the page's current title; everything else shows its command.
    let label = link.command;
    if (link.command === "PageNav") {
      const entry = titles[link.rest.trim()];
      if (entry && entry.title) {
        label = String(entry.title);
      }
    }
    const widgetDeco = Decoration.replace({
      widget: new WikiLinkWidget(link.command, link.rest, label, onLinkClick),
    });
    decos.push(widgetDeco.range(link.from, link.to));
    atomicDecos.push(widgetDeco.range(link.from, link.to));
  }

  // Markers first: a badge sits just before the character at its position, so a
  // caret at that position reads as being to the right of the badge.
  const docLen = doc.length;
  const badges = [];
  for (const b of markerState.positions || []) {
    const pos = Math.max(0, Math.min(Number(b.pos) | 0, docLen));
    badges.push(
      Decoration.widget({
        widget: new MarkerBadgeWidget(String(b.option)),
        side: -1,
      }).range(pos)
    );
  }
  badges.sort((a, b) => a.from - b.from);
  for (const b of badges) {
    decos.push(b);
  }

  const hl = markerState.highlight;
  if (Array.isArray(hl) && hl.length === 2) {
    const from = Math.max(0, Math.min(Number(hl[0]) | 0, docLen));
    const to = Math.max(from, Math.min(Number(hl[1]) | 0, docLen));
    if (from < to) {
      decos.push(Decoration.mark({ class: "cm-marker-highlight" }).range(from, to));
    }
  }

  const seenHeadingLines = new Set();
  const tree = syntaxTree(state);

  for (const { from, to } of [{ from: 0, to: doc.length }]) {
    tree.iterate({
      from,
      to,
      enter(node) {
        const name = node.name;
        if (!ALLOWED_TREE_NODES.has(name)) {
          return;
        }
        // Skip anything completely inside a wikilink range.
        if (insideAnyRange(node.from, node.to, links)) {
          return false;
        }

        if (name.startsWith("ATXHeading")) {
          const level = name.slice("ATXHeading".length);
          const line = doc.lineAt(node.from);
          if (!seenHeadingLines.has(line.from)) {
            seenHeadingLines.add(line.from);
            decos.push(
              Decoration.line({
                class: `cm-md-heading cm-md-h${level}`,
              }).range(line.from)
            );
          }
          return;
        }

        if (name === "HeaderMark") {
          const parent = node.node.parent;
          if (!parent || !parent.name.startsWith("ATXHeading")) return;
          if (selectionTouches(selRanges, parent.from, parent.to)) return;

          let hideTo = node.to;
          if (hideTo < parent.to && doc.sliceString(hideTo, hideTo + 1) === " ") {
            hideTo += 1;
          }
          if (!overlapsAnyRange(node.from, hideTo, links)) {
            decos.push(Decoration.replace({}).range(node.from, hideTo));
          }
          return;
        }

        if (name === "StrongEmphasis") {
          decos.push(Decoration.mark({ class: "cm-md-strong" }).range(node.from, node.to));
          return;
        }

        if (name === "Emphasis") {
          decos.push(Decoration.mark({ class: "cm-md-em" }).range(node.from, node.to));
          return;
        }

        if (name === "EmphasisMark") {
          const parent = node.node.parent;
          if (!parent) return;
          if (parent.name !== "StrongEmphasis" && parent.name !== "Emphasis") return;
          if (selectionTouches(selRanges, parent.from, parent.to)) return;
          if (!overlapsAnyRange(node.from, node.to, links)) {
            decos.push(Decoration.replace({}).range(node.from, node.to));
          }
          return;
        }

        if (name === "InlineCode") {
          decos.push(Decoration.mark({ class: "cm-md-code" }).range(node.from, node.to));
          return;
        }

        if (name === "CodeMark") {
          const parent = node.node.parent;
          if (!parent || parent.name !== "InlineCode") return;
          if (selectionTouches(selRanges, parent.from, parent.to)) return;
          if (!overlapsAnyRange(node.from, node.to, links)) {
            decos.push(Decoration.replace({}).range(node.from, node.to));
          }
        }
      },
    });
  }

  return {
    decorations: Decoration.set(decos, true),
    atomicLinks: Decoration.set(atomicDecos, true),
  };
}

export function createMarkdownDecorationsExtension(onLinkClick) {
  const plugin = ViewPlugin.fromClass(
    class {
      constructor(view) {
        const built = buildDecorations(view, onLinkClick);
        this.decorations = built.decorations;
        this.atomicLinks = built.atomicLinks;
      }

      update(update) {
        const titlesChanged = update.transactions.some((tr) =>
          tr.effects.some((e) => e.is(setTitlesEffect))
        );
        const markersChanged = update.transactions.some((tr) =>
          tr.effects.some((e) => e.is(setMarkerStateEffect))
        );
        if (
          update.docChanged ||
          update.selectionSet ||
          update.viewportChanged ||
          titlesChanged ||
          markersChanged ||
          update.focusChanged ||
          syntaxTree(update.startState) !== syntaxTree(update.state)
        ) {
          const built = buildDecorations(update.view, onLinkClick);
          this.decorations = built.decorations;
          this.atomicLinks = built.atomicLinks;
        }
      }
    },
    {
      decorations: (v) => v.decorations,
    }
  );

  return [
    plugin,
    EditorView.atomicRanges.of((view) => {
      const p = view.plugin(plugin);
      return p ? p.atomicLinks : Decoration.none;
    }),
  ];
}
