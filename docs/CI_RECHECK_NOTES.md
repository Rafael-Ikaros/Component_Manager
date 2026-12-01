# CI recheck — Hotfix 4

Latest inspected run: https://github.com/BH2VSQ/Component_Manager/actions/runs/46309458213

Observed results:
- Android Debug APK build: passed.
- Focused stock scan checks: passed.
- Android inventory regressions: 465 tests executed, 1 failed.
- Sole failure: `StartupFailureDetailsTest.startupReportKeepsErrorTypesButExcludesMessagesAndFilePaths`.
- Version check, server tests, and admin web build: passed.

The test failed because startup diagnostics included `Throwable.message`, which is explicitly prohibited by the privacy regression test. Hotfix 4 removes that field. This change is expected to satisfy the failing assertion but has not yet been run by GitHub Actions; do not regard CI as green until a subsequent workflow run confirms it.

## CI recheck after Rev.6.1

Run #41 (`6caf53f3dec8`): Android Debug APK compilation passed. The test jobs failed only on three assertions: expected database version 16 vs actual 17 in `TypedInventorySchemaMigrationTest` and `BatchJlcDatabaseTest`, plus two `WarehouseTreeRepositoryTest` assertions that still expected an empty filament root / a single manually inserted Polymaker node. Rev.6.2 updates those expectations and adds a v17→v18 reconciliation migration to prevent duplicate preset branches. This recheck is based on log inspection and local Kotlin syntax checks; GitHub Actions must run again to certify the fix.
