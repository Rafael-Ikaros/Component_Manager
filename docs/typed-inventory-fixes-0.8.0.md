# Typed inventory workflow fixes — 0.8.0

This patch is based on `10cc6a434212ff53840c6cea625f67203c32e5e4`.

## Changes

1. **Legacy workbook restore** ensures each usable component category/package pair exists in the current component warehouse tree before inserting the record. It writes a second-level package assignment and an allocation matching the component's complete quantity, and maps inbound movement destinations to that package leaf. Empty or placeholder category/package fields remain unassigned rather than creating meaningless tree nodes.
2. **Filament add crash** is fixed by normalizing one-color/empty color-stop arrays to two equal colors before creating a Compose linear-gradient brush. A single-color spool remains a solid-color tile.
3. **Typed inventory filters** now use independent first-level and second-level selectors. Selecting a first-level category narrows the second-level choices; both selectors combine when filtering. Filter state resets when switching between filament and parts inventory.
4. **Import category selection** queries first-level nodes from the selected typed warehouse root, uses the freshly loaded leaf list when restoring an item's selection, disables selectors when a level is unavailable, and distinguishes missing first-level, unselected first-level, and missing second-level states.
5. **Part photo label** is now `零件照片`; the existing local camera/photo-session workflow is retained.
6. **Stock movement UI** for filament and parts uses a sliding bottom sheet with inbound, outbound, and adjustment modes plus reason/note fields. Part long-press menu no longer contains edit/delete shortcuts; transfer and stock change remain available.
7. **Typed inventory detail** opens when a card is tapped and shows warehouse path, gradient swatch or local part photo, stock/minimum, edit, record movement, print label, delete with confirmation, and the latest eight movement records including location changes.

## Added regression coverage

- Legacy workbook restore creates a previously missing category and package, assigns the imported component, writes its allocation, and mirrors the package leaf in `storage_locations`.
- Typed warehouse first-level lookup returns the parent options for the selected root only.
- Single-color, empty-color, and multi-stop filament tile color-stop normalization are covered by a focused unit test.

## Verification

- `git diff --check`: passed.
- Kotlin parser scan: no syntax-parser diagnostics were reported. The standalone compiler did not have Android/Compose/project dependencies, so this is not a Kotlin type-check or Android build result.
- Android Gradle unit tests and APK build were not run in this environment: Gradle 8.11.1 is not installed/cached and the wrapper download host could not be resolved. Run the full commands in `UPDATE_GUIDE.md` before merging.
