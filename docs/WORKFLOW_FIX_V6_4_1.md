# Workflow fix for Rev.6.4.1

## Background

The GitHub Actions run for commit `cfd371717af91bb0e9b23c00185529f4c0453b67` failed in `:app:compileDebugKotlin` at `FilamentQuoteWorkspaceScreen.kt` in the quote-set CSV export code.

The CSV row was built from a heterogeneous `listOf(...)` containing `q.multicolor` (`Boolean`) alongside `String` values. Kotlin therefore inferred a list element type broad enough that the subsequent `replace(...)` call was not valid.

## Fix

The export now converts `q.multicolor` to a string before building the row and uses the explicitly named `value` string in the CSV escaping lambda. CSV columns, quoting, and export destination remain unchanged.

## Validation

- Patch applies against the supplied Rev.6.4 source archive.
- `git diff --check` passes.
- ZIP archive integrity and extracted source/patch equivalence are checked when packaging.
- A full Android Gradle build was not run in this environment because the Gradle 8.11.1 wrapper distribution is not locally cached and network access to `services.gradle.org` is unavailable. The GitHub Actions workflow should be rerun after pushing this fix.
