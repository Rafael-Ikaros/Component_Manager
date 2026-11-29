# v0.7.11 Android CI comprehensive follow-up

## Exact failed run inspected

- Workflow: `CI`
- Run: https://github.com/BH2VSQ/Component_Manager/actions/runs/46265609147
- Failed commit: `092fad5cb334011ef88fc2d2848c0c98cb461e30`
- Failed job: `android-check`
- Other jobs in that run: `server-test`, `version-check`, and `admin-web-build` all passed.
- The `Build Android debug APK` step passed. The failure occurred later in `Run Android inventory regressions`.
- Gradle reported `451 tests completed, 13 failed`.

## All 13 failures classified

### Batch JLC database tests (5)

- `costFlowsAndUnknownInbound`
- `mixedInboundUpdatesAllocationsAndReplayDoesNotDuplicate`
- `versionFourUpgradeCreatesReceiptsAndPreservesStock`
- `orderReceiptsPreventInboundAcrossDifferentImportSessions`
- `codeListCanRestockAgainAfterStartingANewDraft`

The tests still assumed the retired physical shelves `A` and `B` were valid component locations. The new model resolves a component location from the current `元件种类 / 封装` leaf. Their fixtures now seed a real `inventory_groups` package leaf under `lcsc-root-ic` and the matching `storage_locations` path. The migration assertion now compares with `InventoryDatabaseHelper.DATABASE_VERSION` rather than the obsolete hard-coded value `12`.

The final test also exposed a production mismatch: `BatchJlcCommitPlanner` rejected an empty cached location before `commitBatchJlc` could resolve it from category and package. The planner now accepts blank or retired cached locations and groups quantity overflow checks by SKU. The transactional commit remains responsible for resolving and validating the actual current package leaf. A regression test covers planning a ready row with no cached location.

### PACK workbook restore tests (3)

- `restoreIgnoresDeletedLegacyDestinationAndUsesCurrentPackageLeaf`
- `exportAndRestorePreserveSqlNullAndOriginalVersions`
- `restorePreservesTablesAndRejectsReplay`

Their shared setup used `InventoryDatabaseHelper(context).use {}`. `SQLiteOpenHelper` is not `AutoCloseable`, so Robolectric raised `ClassCastException` before the restore assertions ran. Setup now closes the helper explicitly with `try/finally`, and seeds both the package leaf node and its `storage_locations` mirror. The mirror is required because the current warehouse resolver reads the second-level path from that table.

### Batch code import Compose tests (3)

- `parsedCodesUseExistingMetadataAndOnlyCommitAfterReview`
- `correctedReimportDoesNotChangeDraftBeforeChoiceAndReplaceUsesNewQuantities`
- `explicitAppendRetainsOriginalRowsAndCancelLeavesThemUnchanged`

Fixtures now create current package leaves for `SOT-23` and `SMD` instead of shelf `A`. Assertions use the resolved package-leaf ID. The test helper waits for an enabled screen action, proving the persisted draft has completed its one-time legacy normalization before navigating to the Capture tab. This removes a race where the Capture chip appeared before the draft-restoration `LaunchedEffect` had changed the selected page.

The same run also revealed a production issue in corrected re-import: `CodeImportResolution.Replace` preserves existing row IDs and resets the rows to `Pending`, while the importer only reprocessed newly created IDs. Replaced rows were therefore left pending. The importer now explicitly reprocesses replaced row IDs through the pending-row metadata and warehouse-resolution path, then processes genuinely new captured rows.

### Other Compose tests (2)

- `restoredEditKeepsOpeningVersionAndRemainsAnEditWhenComponentDisappears`
- `hundredPackageDraftCanScrollToLastEntryAndEditIt`

The editor fixture now supplies a valid `集成电路 / SOT-23` package leaf, so its save callback is reachable under the current form validation. The 100-row batch navigation test now expects the restored rows on the Pending tab, because legacy `Ready` drafts are deliberately reset to `Pending` until their package leaves are recalculated. It seeds the same current package leaf so the edit dialog can resolve the selected package.

## Files changed in this follow-up

- `android-client/app/src/main/java/com/componentvault/android/data/BatchJlcModels.kt`
- `android-client/app/src/main/java/com/componentvault/android/ui/screen/BatchJlcInboundScreen.kt`
- `android-client/app/src/test/java/com/componentvault/android/data/BatchJlcDatabaseTest.kt`
- `android-client/app/src/test/java/com/componentvault/android/data/BatchJlcModelsTest.kt`
- `android-client/app/src/test/java/com/componentvault/android/data/InventoryWorkbookServiceTest.kt`
- `android-client/app/src/test/java/com/componentvault/android/ui/screen/BatchCodeImportUiTest.kt`
- `android-client/app/src/test/java/com/componentvault/android/ui/screen/InventoryDraftRecoveryTest.kt`
- `android-client/app/src/test/java/com/componentvault/android/ui/screen/InventoryNavigationUiTest.kt`
- `docs/CHANGELOG.md`

## Verification status

- All 13 failures from the inspected run have an identified code/test cause and a corresponding source change in this patch.
- Static review confirms the failing current-model fixtures use category/package leaves rather than retired shelf IDs. The v4 migration test deliberately retains an `A` shelf inside its legacy database fixture so the migration path is still tested against historical data.
- The blank-location batch planning regression is explicitly covered by a new unit test.
- The patch is generated against the exact failed commit `092fad5cb334011ef88fc2d2848c0c98cb461e30` and is checked for whitespace and clean application.
- **The full Gradle suite has not yet been rerun against this follow-up patch.** This container has no Android SDK or Gradle distribution, and DNS resolution for `services.gradle.org` fails. The last GitHub run proves `assembleDebug` passed before these follow-up edits, but it does not prove this new patch passes. A new GitHub Actions run remains the final verification.

## Local verification command

From `android-client`:

```powershell
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
```

The CI result should show the complete Android test suite with zero failures before this patch is treated as green.
