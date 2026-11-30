# CI Hotfix 4 — Startup diagnostic redaction

Base commit: `3aa2d1e4092681ca45c20e4a05f8a837ad3e0547`

The latest CI run passed the focused stock scan tests and all but one Android regression test. The remaining failure was `StartupFailureDetailsTest.startupReportKeepsErrorTypesButExcludesMessagesAndFilePaths`.

Cause: Hotfix 3 had added `Throwable.message` to the startup report. Exception messages can contain QR payloads, order contents, credentials, or local file paths. The existing test intentionally requires exception messages to be excluded.

Fix: keep exception class names and filtered app/SQLite stack frames, but omit all exception messages. This preserves useful type/line diagnostics without disclosing exception text.
