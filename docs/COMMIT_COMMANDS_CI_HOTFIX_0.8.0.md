# Git commands: Component Manager 0.8.0 CI schema hotfix

Base commit: `ed2f6a7407b479b144b36b616b9a24dfefbcf732`

```powershell
git switch --create fix/android-typed-stock-v16-migration ed2f6a7407b479b144b36b616b9a24dfefbcf732

git apply --check .\Component_Manager-ci-schema-v16-migration.patch
git apply .\Component_Manager-ci-schema-v16-migration.patch
git diff --check

# Focused regression tests
gradle -p android-client :app:testDebugUnitTest `
  --tests 'com.componentvault.android.data.TypedInventorySchemaMigrationTest' `
  --tests 'com.componentvault.android.data.BatchJlcDatabaseTest.versionFourUpgradeCreatesReceiptsAndPreservesStock' `
  --tests 'com.componentvault.android.data.MovementLabelResolutionTest' `
  --tests 'com.componentvault.android.ui.screen.InventoryDraftRecoveryTest' `
  --tests 'com.componentvault.android.ui.screen.MovementScanFlowTest' `
  --console=plain

# Full Android unit test suite
gradle -p android-client :app:testDebugUnitTest --console=plain

git add android-client/app/src/main/java/com/componentvault/android/data/InventoryDatabaseHelper.kt `
        android-client/app/src/test/java/com/componentvault/android/data/BatchJlcDatabaseTest.kt `
        android-client/app/src/test/java/com/componentvault/android/data/TypedInventorySchemaMigrationTest.kt `
        docs/CI_HOTFIX_0.8.0_SCHEMA_MIGRATION.md `
        docs/COMMIT_COMMANDS_CI_HOTFIX_0.8.0.md
git commit -m "fix(android): migrate typed parts minimum stock column"
git push -u origin fix/android-typed-stock-v16-migration
```

The changes keep the application version at `0.8.0` / Android versionCode `35`; this is a database migration and CI correction, not a feature release.
