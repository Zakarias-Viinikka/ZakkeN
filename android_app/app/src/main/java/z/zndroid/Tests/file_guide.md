# Tests - file guide
Checked 2026-12-20.

Dev checks, the Dev Tools screen, and the older AppTest classes. RegisterTests lists host JVM tests.

- DevCheck.kt: DevCheck, DevCheckResult, DevCheckStatus and pass/fail/skip helpers.
- DevCheckRegistry.kt: the one list of checks (schema, migration, session, mirror.vs.yrs, outbox, ops). The e2e runs this.
- DevToolsPage.kt: the Dev Tools screen (run all, per-check run, wipe/seed actions).
- AppTest.kt: old test interface and TestResult.
- RegisterTests.kt: list for `./gradlew test`.
- MigrationTest.kt, SchemaSyncTest.kt, SessionMonotonicityTest.kt, TransactionTest.kt: old AppTest implementations / host tests.
- CheckIfTablesInSync.kt: CheckIfTablesInSync.checkPageSync, still used by the CHECK_SYNC broadcast.
- MirrorVsYrsCheck.kt, OutboxIntegrityCheck.kt, OutboxReplayCheck.kt, OpsChecks.kt: check bodies called from DevCheckRegistry.
- Actions.kt: wipe / seed dev actions (Wipe all page data etc.).

Entry points: DevCheckRegistry.kt (checks), DevToolsPage.kt (screen), RegisterTests.kt (JVM tests).
