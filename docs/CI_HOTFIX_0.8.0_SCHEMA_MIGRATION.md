# Component Manager 0.8.0 CI hotfix: typed inventory schema migration

## Failure observed

The CI run for commit `ed2f6a7407b479b144b36b616b9a24dfefbcf732` successfully built the Android debug APK and completed the backend and admin-web jobs. Robolectric dependency downloads also succeeded after the Maven mirror configuration.

The remaining failures were:

- `MovementLabelResolutionTest.originalJlcPackageResolvesBySkuAndQueuesOneForReview`
- `InventoryDraftRecoveryTest.scanReviewRestoresWithoutWritingStockAndDiscardClearsSnapshot`
- `InventoryDraftRecoveryTest.createdImportLocationRefreshesParentInventory`
- `MovementScanFlowTest.successfulScanClosesCameraAndOnlyExplicitRescanAddsAnotherCount`
- `BatchJlcDatabaseTest.versionFourUpgradeCreatesReceiptsAndPreservesStock`

The four ViewModel failures occurred while the dashboard prepared the typed low-stock SQL query. Version 16's fresh-install schema had `misc_inventory.min_stock`, but the version 15 -> 16 migration did not add that column to existing `misc_inventory` tables. The migration already normalized `image_url` and the filament minimum-stock fields, but omitted the parts minimum-stock field.

The remaining database test still expected `PRAGMA user_version = 15`, although the application database version is now 16.

## Changes

- Add `misc_inventory.min_stock INTEGER NOT NULL DEFAULT 0 CHECK(min_stock >= 0)` in `normalizeWarehouseTree` when the column is missing. Existing part quantities are preserved and the new minimum defaults to zero.
- Update the version-four upgrade regression assertion to expect database version 16.
- Add `TypedInventorySchemaMigrationTest` to simulate a version-15 `misc_inventory` table, open it through the current helper, and verify that version 16 migration adds the new column without losing existing quantity.

## Validation status

- Source-level migration assertions: passed.
- `git diff --check`: passed.
- Patch application check against the source snapshot of `ed2f6a7407b479b144b36b616b9a24dfefbcf732`: passed.
- Android Gradle/Robolectric tests: not run in this environment because the Gradle 8.11.1 wrapper distribution is not cached and `services.gradle.org` is unreachable from this environment. Run the focused tests and full CI after applying the patch.
