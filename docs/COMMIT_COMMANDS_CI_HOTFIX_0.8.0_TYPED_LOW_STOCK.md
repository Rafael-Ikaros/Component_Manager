# Commit commands — CI hotfix 3

Base: `0164f1f0c9fa7e3310f9bbf32a0af1518a4cf051`

```powershell
git switch --create fix/android-typed-low-stock-dashboard 0164f1f0c9fa7e3310f9bbf32a0af1518a4cf051

git apply --check .\Component_Manager-ci-hotfix3-typed-low-stock.patch
git apply .\Component_Manager-ci-hotfix3-typed-low-stock.patch
git diff --check

Push-Location .\android-client
.\gradlew.bat assembleDebug --console=plain
.\gradlew.bat :app:testDebugUnitTest `
  --tests 'com.componentvault.android.data.TypedInventorySchemaMigrationTest' `
  --tests 'com.componentvault.android.data.MovementLabelResolutionTest' `
  --tests 'com.componentvault.android.ui.screen.InventoryDraftRecoveryTest' `
  --tests 'com.componentvault.android.ui.screen.MovementScanFlowTest' `
  --console=plain
Pop-Location

git add .github/workflows/ci.yml android-client docs
git commit -m "fix(android): repair typed low-stock dashboard query and v16 migration"
git push -u origin fix/android-typed-low-stock-dashboard
```

Do not merge until the resulting CI run is green. App version remains `0.8.0` / Android `versionCode 35` because this is a CI and migration correction, not a feature-version bump.
