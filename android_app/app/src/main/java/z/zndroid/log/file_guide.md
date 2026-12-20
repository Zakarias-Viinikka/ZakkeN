# log - file guide
Checked 2026-12-20.

Logging to logcat and the logs table.

- Logger.kt: object Logger (i/w/e/log), Dispatchers.IO, transaction buffering via DbTransactionElement. Entry point for logging.
- ViewPageLogs.kt: page-open and page-load log helpers.
- LogEntry.kt: log row data class.
- LogDateHelpers.kt: Unix timestamp conversion for query ranges.
- PageLoadTiming.kt: in-app page open timing milestones, logged as one record.

Entry points: Logger.kt.
