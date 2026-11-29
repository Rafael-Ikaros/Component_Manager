# v0.7.11 CI follow-up fix

## Failed run inspected

- Workflow: `CI`
- Run: https://github.com/BH2VSQ/Component_Manager/actions/runs/46264612147
- Failed commit: `e1712f5d034f303d59613f4a616844f50d1b1620`
- Failed job: `android-check`

## What the run actually showed

The `Build Android debug APK` step succeeded. The job then failed in `Run focused stock scan checks` while Gradle compiled the Android unit-test source set (`:app:compileDebugUnitTestKotlin`). The failures were two stale test calls to `BatchJlcInboundScreen`:

- `BatchCodeImportUiTest.kt:62` passed the removed initial-location string as the third positional argument.
- `InventoryNavigationUiTest.kt:99` passed the removed initial-location string and consequently had too many arguments.

The production composable now accepts `appPreferences`, `syncConfiguration`, `onDismiss`, and `onCommitted` only.

## Fix

Both test call sites now use named arguments for those four current parameters. No production runtime behavior was changed in this follow-up.

## Validation status

- Static call-site scan: only the production call and the two corrected tests remain; all use the current four-parameter signature.
- Patch whitespace and application checks: passed against the packaged `e1712f5d` source snapshot.
- Local Gradle execution: unavailable in this container because Gradle and Android SDK are not installed.
- The next GitHub Actions run must confirm `compileDebugUnitTestKotlin` and the selected Android tests execute successfully. This note does not claim that the new workflow run has passed.
