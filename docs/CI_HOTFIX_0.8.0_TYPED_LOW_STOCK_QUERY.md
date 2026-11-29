# CI hotfix 3 — typed low-stock dashboard and v16 migration

Base commit: `0164f1f0c9fa7e3310f9bbf32a0af1518a4cf051`

## Root causes fixed

1. `InventoryRepository.loadTypedLowStockItems()` used `ORDER BY CAST(quantity AS REAL)` directly on a compound `UNION ALL` query. SQLite requires compound-query `ORDER BY` terms to resolve to output columns/aliases, so preparing the query failed during the first dashboard load. The union is now wrapped in a derived table and the outer query sorts the numeric quantity.
2. The `misc_inventory.min_stock` migration was accidentally nested in the `oldVersion < 13` branch. Databases upgrading from v15 to v16 never execute that branch. The idempotent column check now lives in `normalizeWarehouseTree()`, which is called for the v16 migration and also protects older schema normalization paths.
3. Startup diagnostics now include exception messages and more relevant stack frames so future SQLite failures show the actual SQL error and caller.

## Regression coverage

`TypedInventorySchemaMigrationTest` now simulates the v15 table shape, upgrades it to v16, preserves the existing quantity, and invokes `InventoryRepository.loadDashboardSnapshot()` to exercise the exact low-stock SQL. The focused Android CI step explicitly runs this test.

The existing CI inventory regression step continues to run `InventoryDraftRecoveryTest` and `MovementScanFlowTest`, which failed during initial dashboard loading before this fix.

## Validation performed for this patch

- `git diff --check`: passed.
- SQLite 15→16 column-add and low-stock query smoke test: passed using Python's SQLite engine.
- Kotlin/Android Gradle tests: not run in this patch-generation environment. GitHub Actions must confirm the full result after the patch is pushed.

No database data is deleted. Existing `misc_inventory.quantity` is preserved; migrated `min_stock` defaults to `0`.
