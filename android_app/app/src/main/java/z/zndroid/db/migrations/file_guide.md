# db/migrations - file guide
Checked 2026-12-20.

Schema versioning. MigrationManager walks SchemaVersion from the persisted version to LATEST on init.

- MigrationManager.kt: the migration walk-loop, run from DbManager.init. Entry point.
- SchemaVersion.kt: enum of versions with their updateOnce steps. Bump LATEST here and add a frozen VersionN file.
- schemas/FrozenTable.kt: the FrozenTable/table snapshot types used from V3 onward.
- schemas/Version0.kt .. Version7.kt: frozen snapshots per schema version (V0-V2 older style, V3+ FrozenTable lists). Never edit an existing frozen version; add the next one.

Entry points: MigrationManager.kt, SchemaVersion.kt.
