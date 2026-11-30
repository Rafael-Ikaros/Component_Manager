# Rev.6.8 — Filament label content and stock gauge consistency

## Filament inventory labels

- Printed filament labels now contain only the brand, filament material/type, color name, and the inventory QR code.
- The filament color is carried in the label seed and persisted in the print queue snapshot. Queue JSON is now version 5; older queue snapshots without a color field remain readable.
- The same three text fields are used by the standard raster QR renderer, editable default label layout, text-only labels, and PDF label rendering paths. Previously saved editable print-queue layouts are also normalized at render time so stale SKU/QTY/location text blocks do not reappear on reprints.
- SKU, RFID/record identifiers, package text, quantity, stock amounts, and location are not rendered as visible filament-label content. The QR continues to encode the inventory identity.

## Remaining-weight gauge

- The gauge track now uses a fixed neutral light-gray color (`#E1E4E8`) for every filament, independent of filament color and luminance.
- The filled portion continues to use the filament's actual color/gradient.

## Compatibility and validation

- Existing inventory records are unchanged; the color is read from the existing filament color-name field.
- Existing saved label queues remain readable when their seed snapshots do not contain the new optional color field.
- Added/updated unit coverage for label text fields, default editable QR layout, queue color round-trip, and the fixed gauge track color.
- Full Gradle unit tests could not be run in this environment because the Gradle wrapper distribution was not cached and `services.gradle.org` could not be resolved. Kotlin parser checks reported no syntax diagnostics.
