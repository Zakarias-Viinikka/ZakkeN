# markdown_conversion - file guide
Checked 2026-12-20.

The CM6 editor side. Only cm.kt talks to JS.

- cm.kt: object Cm, the public API facade, and CmHost. Public API unchanged; the suspending reads and the test hooks below are one-line delegations.
- cm_types_sent_over_the_js_bridge.kt: CM_EDITOR_URL, CM_BRIDGE_READ_TIMEOUT_MS, CmEvent, PageTitle, MarkerOverlay, MarkerDecorationCounts, FullSnapshot, CaretPlacement, Snapshot.
- cm_raw_input_parsed_from_the_bridge.kt: RawInput, rawEditorId, parseRawInput.
- cm_bridge_reads_that_suspend_for_an_answer.kt: internal object CmBridgeReadsThatSuspendForAnAnswer; Cm's suspending reads delegate to it.
- cm_bridge_test_driving_hooks.kt: internal object CmBridgeTestDrivingHooks. userType, userKey, userClear, markerDecorationCounts, wikilinkLabels, and the callback forms of hasFocus, getText, getSelection. Cm forwards to these one line each.
- PageEditorHost.kt: owns the shared host WebView (editor_host.html) that all blocks live in.
- edit.kt: applyChanges, applying CM change coordinates to old text.
- keys.kt: decide (key event -> Intent -> Decision), Intent, splitUtf16.
- main_for_on_link_click/: `[[command|rest]]` click handler, one file per command. Own file_guide.md.

Entry points: cm.kt (Cm), keys.kt (decide), edit.kt (applyChanges).
