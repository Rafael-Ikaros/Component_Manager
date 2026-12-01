# CI Hotfix 4 — Startup diagnostic redaction

Base commit: `3aa2d1e4092681ca45c20e4a05f8a837ad3e0547`

The latest CI run passed the focused stock scan tests and all but one Android regression test. The remaining failure was `StartupFailureDetailsTest.startupReportKeepsErrorTypesButExcludesMessagesAndFilePaths`.

Cause: Hotfix 3 had added `Throwable.message` to the startup report. Exception messages can contain QR payloads, order contents, credentials, or local file paths. The existing test intentionally requires exception messages to be excluded.

Fix: keep exception class names and filtered app/SQLite stack frames, but omit all exception messages. This preserves useful type/line diagnostics without disclosing exception text.

# CI Hotfix 5 — Filament preset migration and Android test expectations

Base commit: `6caf53f3dec8` (Rev.6.1 CI callback/import hotfix).

The next CI run confirmed that `assembleDebug` and Kotlin compilation now pass. The remaining Android failures were stale schema/tree assertions and a duplicate `Polymaker` created by the test fixture:

- The database schema is now version 18, but migration tests still expected 16.
- The filament warehouse is intentionally pre-seeded with brand/material branches, but the old test still required every root to be empty.
- `WarehouseTreeRepositoryTest` manually inserted another `Polymaker` even though it is now a built-in preset.
- Databases that already had a custom brand with the same display name could receive a duplicate preset branch.

Fix: advance the schema to v18, reconcile preset branches using deterministic IDs, merge same-name legacy brand/material nodes without deleting filament records, enqueue changed entities for sync, and update the tests to assert the pre-seeded tree. A regression test covers merging a pre-existing custom `Polymaker / PLA` branch.
