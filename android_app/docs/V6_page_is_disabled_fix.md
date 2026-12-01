# Fix: V5 -> V6, pages.page_status (BLOB) becomes pages.page_is_disabled (TEXT)

Written 2026-12-01. Written by an AI that had read the tree. Every file and
symbol below exists as described. Your job is to land this so that
`./gradlew :app:compileDebugKotlin :app:compileReleaseKotlin` passes and the
schema drift check at preBuild passes.

> Historical plan, kept for the reasoning. V6 shipped 2026-12-01 and
> `SchemaVersion.LATEST` is V6. The steps below describe how it was done,
> not work still to do.

## Why

Rust `client_table_blueprints` changed the `pages` table: column
`page_status` (BLOB) is gone, and `page_is_disabled` (TEXT, default "false")
took its place at index 3. Android's Kotlin has not followed. The host-side
schema drift detector aborts gradle preBuild, and five Kotlin files no longer
compile against the regenerated UniFFI bindings in
`app/src/main/java/rustlib/`.

The `every_block_in_existence` table has carried a per-row `page_is_disabled`
TEXT column since V0->V1, and existing reads already use it. After this
change the page-level truth and the block-level mirrors agree.

## Ground rules

- Do not edit anything under `app/src/main/java/rustlib/` or
  `app/src/main/java/com/`, or `app/src/main/java/cascade/rapier2d_wrapper.kt`.
  Those are generated and copied by `update.sh`.
- Do not change behaviour beyond what the new schema forces. Do not add
  features. Do not touch `complete_e2e/` or `e2e_android_tests/`.
- Never call `unwrap()`. Readings that can fail return `Result<T>`. If a
  place cannot return a Result, log with the three things the codebase uses:
  the message, the method, the file path, via `android.util.Log`.
- Kotlin files are written by hand here; format matches the files you edit.
- Verify: `cd android_app && ./gradlew :app:compileDebugKotlin :app:compileReleaseKotlin`
  and `./gradlew :app:schemaDriftCheck`. All three must pass. Do not skip
  `schemaDriftCheck` by passing `-x`.

## Read these first (in this order)

1. `docs/android.md` section "Schema" and the note about V5 being stale.
2. `app/src/main/java/z/zndroid/db/migrations/SchemaVersion.kt`
3. `app/src/main/java/z/zndroid/db/migrations/schemas/Version4.kt` (whole file)
4. `app/src/main/java/z/zndroid/db/migrations/schemas/Version5.kt` (whole file)
5. `app/src/main/java/z/zndroid/db/schema/TableDescriptors.kt`
6. `app/src/main/java/z/zndroid/db/reads/Reads.kt`
7. `app/src/main/java/z/zndroid/executor/TableWrites.kt`
8. `app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/{Bootstrap,ApplyLetter,Recovery,Login}.kt`
9. `app/src/main/java/z/zndroid/executor/Operations.kt`
10. `app/src/main/java/z/zndroid/actions/PageActions.kt`
11. The Rust reference for what the new API does:
    `cqrs_state_synchronization/data_builder_for_operations_that_need_to_be_correct/src/{disable_page.rs,merge_page.rs,uniffi_exports.rs}`
    and `cqrs_state_synchronization/executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db/src/page_executor/operations.rs`

## The exact changes, in order

### 1. New frozen snapshot: `schemas/Version6.kt`

Copy `Version5.kt` to `Version6.kt`. In the `pages` FrozenTable, replace the
`ColumnDef("page_status", "BLOB", ...)` line with:

    ColumnDef("page_is_disabled", "TEXT", primaryKey = false, notNull = true, unique = false, defaultValue = "false", autoincrement = false)

Everything else in that file is unchanged. Keep its list positions identical
(the column sits at index 3, after `blobbed_page`). Rename the object to
`Version6` and update its header comment to say "V6 = V5 with pages.page_status
removed and pages.page_is_disabled added at the same index".

### 2. `SchemaVersion.kt`

- Add enum entry `V6(6)` mirroring `V5`:
  `bootstrap` calls `createSnapshotTables(db, Version6.tables)`;
  `snapshotTables` returns `Version6.tables`;
  `updateOnce` returns `this`.
- `V5.updateOnce` currently returns `V5`; change it to `V6`.
- `LATEST` changes from `V5` to `V6`.
- `V5.updateOnce` does the data conversion, described next.

### 3. The V5 -> V6 data conversion

The old `page_status` BLOB held a yrs CRDT `YrsActivePages` document. The new
column stores the inverted answer as plain text. Two operations are needed:

- For each row in `pages`, read the raw `page_status` BLOB.
- If it is empty (`ByteArray(0)`) or the row's `YrsActivePages` document says
  the page is still active, write `"false"`. If it says disabled, write
  `"true"`.
- Old rows that are already converted come back as a text column; skip them.

The Rust years wrapper exposes, in generated Kotlin
`rustlib.my_yrs_lib`:

    class YrsActivePages(bytes: ByteArray) { fun isPageActive(pageId: String): Boolean; fun destroy() }

That class is already used in `Bootstrap.kt` today. A matching undo direction
is NOT needed: web's `version3.rs` did the equivalent conversion the other way
when moving from the text column to the blob; read it for reference (path:
`cqrs_state_synchronization/web_interface/...` -- search for `version3`).

Implementation shape in `V5.updateOnce`:

1. Read all rows from `pages` with columns `page_id` and `page_status`.
2. For each row, produce the new text value.
3. Drop and recreate `pages` via `Version6.tables` (or, if `add_column` /
   `remove_column` on `LiveForever` work on a column that has data, do a
   `swap_columns`-style change instead). Prefer the add-column path if it
   preserves rows without a copy; otherwise a full read + create + insert
   walk of every row works and is what version3.rs did.
4. End with the `pages` table having exactly `Version6`'s column list, in
   that order.

`LiveForever` in `app/src/main/java/com/z_db/android_mascot` exposes
`createTable`, `createForeignTable`, `dropTable`, `getData`, `insertData`,
`addColumn`, `removeColumn`, `swap_columns`, `copyTable`. Use what the code
already uses elsewhere in `SchemaVersion.kt`; do not invent new methods.

`YrsActivePages` is loaded from the shipped `.so`. If it throws inside a
host JVM test, that is expected; the migration only runs on device.

### 4. `TableDescriptors.kt`

In `object PagesTableSchema`, replace

    val pageStatus = ColumnDescriptor("page_status", "BLOB") { (it as Col.Blob).v1 }

with

    val pageIsDisabled = ColumnDescriptor("page_is_disabled", "TEXT") { (it as Col.Text).v1 }

and update `allColumns` to `listOf(id, pageId, blobbedPage, pageIsDisabled, version, isMainMenuPage)`.

### 5. `Reads.kt`

- `getActivePagesBlob(pageId)` becomes `getPageIsDisabled(pageId): Result<Boolean>`,
  selecting `PagesTableSchema.pageIsDisabled` and comparing to `"true"`.
- `isPageDisabled(pageId)` still queries the block mirror. Leave it as is;
  the two are equivalent after the migration.
- Any caller of `getActivePagesBlob` must be updated. Today that is
  `actions/PageActions.kt` (`disablePage`) and
  `sync/owner_of_interacting_with_server/ApplyLetter.kt` (`applyDisable`).

### 6. `TableWrites.kt`

`updatePagesStatus(pageId, blob)` writes a BLOB into `pageStatus`. Change it
to write TEXT:

    internal suspend fun setPageIsDisabled(pageId: String, disabled: Boolean) {
        setColumnWhere(
            table = PagesTableSchema.TABLE_NAME,
            keyCol = PagesTableSchema.pageId.name,
            keyValue = pageId,
            column = PagesTableSchema.pageIsDisabled.name,
            newValue = Col.Text(if (disabled) "true" else "false")
        )
    }

Rename at every call site. Today that is `executor/Operations.kt`
`disabledPageRequiresThreeDbActions`, and `sync/owner_of_interacting_with_server/ApplyLetter.kt`.

### 7. `executor/Operations.kt`

`disabledPageRequiresThreeDbActions` will not compile: `EverythingForDisablePage`
in the regenerated bindings has only two fields, `pageId` and `clientLoveLetter`.
Its `pagesUpdate` no longer exists. Match the Rust
`disabled_page_requires_three_db_actions` (read it, path above):

    Rust: update_pages_status(page_id, true) ; mark_all_blocks_for_page_disabled(page_id) ; insert_into_client_love_letter(client_love_letter)

So:

    setPageIsDisabled(ctx.pageId, true)
    markAllBlocksForPageDisabled(ctx.pageId)
    insertClientLoveLetter(
        snapshotOfEdit = ctx.clientLoveLetter.snapshotOfEdit,
        loveLetterSketch = ctx.clientLoveLetter.loveLetterSketch,
        sessionId = ctx.clientLoveLetter.sessionId,
        targetId = ctx.clientLoveLetter.targetId
    )

The two other stale `pagesUpdate` references in `Operations.kt` (line ~54,
inside the same function) disappear with this change. Check the whole file
compiles; no other function in it references `pagesUpdate`.

### 8. `actions/PageActions.kt` `disablePage`

Today:

    val activeBlob = getActivePagesBlob(pageId).getOrThrow()
    val active = YrsActivePages(activeBlob)
    if (!active.isPageActive(pageId)) return@withTransaction false
    val ctx = disablePage(pageId, sessionId, activeBlob)

The new `disablePage(pageId, sessionId)` builder in the regenerated bindings
has no `activeBlob` parameter. Replace the above with:

    if (getPageIsDisabled(pageId).getOrThrow()) return@withTransaction false
    val ctx = disablePage(pageId, sessionId)

Delete the `YrsActivePages` import if nothing else in the file uses it.

### 9. `sync/.../Bootstrap.kt`

`PageSnapshot` in the regenerated bindings is
`{pageId: String, blobbedPage: ByteArray, pageStatus: String, isMainMenuPage: Boolean}`:
`pageStatus` is now a TEXT column value, one of `"true"` / `"false"` / empty.
`LoveLetter.DisablePage` now takes only `pageId`.

Replace `applyBootstrapPage`'s disabled branch with:

    if (page.pageStatus == "true") {
        val disabled = applyLetter(LoveLetter.DisablePage(pageId = page.pageId))
        if (disabled is ApplyResult.Gated) {
            throw IllegalStateException("bootstrap: gated while disabling page ${page.pageId}")
        }
    }

and delete the `pageIsActive` helper entirely (it used `YrsActivePages` and
`snapshotOfEdit`). Delete the `YrsActivePages` import.

### 10. `sync/.../ApplyLetter.kt`

- `LoveLetter.DisablePage` now takes only `pageId`. Change the branch:

      is LoveLetter.DisablePage -> applyDisable(letter.pageId)

- `applyDisable(pageId, snapshot)` becomes `applyDisable(pageId)`.
- Inside it:

      val status = getActivePagesBlob(pageId).getOrThrow()
      val plan = buildMergeDisable(pageId, snapshot, status)

  becomes

      val plan = buildMergeDisable(pageId)

  The Rust `build_merge_disable` now takes only `page_id` and returns a plan
  with `new_blob = None`, `set_page_disabled = true`, `changed = true`.
- `executePlan` uses `plan.newStatus`, which no longer exists on `MergePlan`.
  `MergePlan` in the regenerated bindings has: `pageId`, `newBlob`,
  `setPageDisabled`, `isNewPage`, `reconcile`, `finalBlocks`, `changed`,
  `isMainMenuPage`. So delete the `newStatus` block and the corresponding
  `updatePagesStatus` / `setPageIsDisabled` call, and instead:

      if (plan.setPageDisabled) setPageIsDisabled(plan.pageId, true)

  before the existing `markAllBlocksForPageDisabled(plan.pageId)` call. Keep
  the block reconcile loop unchanged.
- Remove the now-unused `getActivePagesBlob` import; add `getPageIsDisabled`
  only if you actually use it.

### 11. `sync/.../Recovery.kt`

Line ~104 passes `snapshotOfEdit = it.clientBlob` to something that now does
not accept it. Read the file and either drop the parameter or change the
call to the new shape; check its own use of `clientBlob` before removing the
field. This is the only remaining place that constructs a letter with a
snapshot for a variant that no longer has one. (If `clientBlob` is a page
snapshot used elsewhere in that file, leave the field and only drop the
argument.)

### 12. `android_app/docs/AI_READ_THIS.md`

Update the pages table line to list `page_is_disabled` instead of
`page_status`; change the "LATEST is V4" claim to V6; add a line under
Schema saying the bump happened on 2026-12-01 and what the old column held.

### 13. `android_app/docs/MISSING_AND_STALE.md`

Add a short entry: the V5 frozen snapshot still holds `page_status`; V6 is
the live shape; anything comparing to V5 must not be believed.

## Verification

Run all three of these from `android_app/`:

    ./gradlew :app:compileDebugKotlin :app:compileReleaseKotlin
    ./gradlew :app:schemaDriftCheck

If the drift check says any column is still off, the snapshot file and
`TableDescriptors.kt` disagree with Rust; fix the file the message names.
The drift detector's own hints (sections A and B of its output) are accurate;
copy the exact suggestion it prints.

## Things this file explicitly does NOT ask for

- Do not add backlinks back.
- Do not touch `enter_lonewolf`, `Login.kt`, `ReceiveLoop.kt`, `SendLoop.kt`
  beyond the one `Recovery.kt` call above.
- Do not add features or tests.
- Do not renumber other versions.
- Do not change the app on the emulator or any adb command.
