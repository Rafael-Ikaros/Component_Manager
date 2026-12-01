package com.componentvault.android.data

/** Brand/material presets derived from the supported RFID tag families. */
internal object FilamentWarehousePreset {
    val brands: Map<String, List<String>> = linkedMapOf(
        "Bambu Lab" to listOf(
            "ABS", "ABS-GF", "ASA", "ASA-Aero",
            "ASA-CF", "PA-CF", "PA6-CF", "PA6-GF",
            "PAHT-CF", "PC", "PC FR", "PET-CF",
            "PETG Basic", "PETG HF", "PETG Translucent", "PETG-CF",
            "PLA Aero", "PLA Basic", "PLA Dynamic", "PLA Galaxy",
            "PLA Glow", "PLA Impact", "PLA Lite", "PLA Marble",
            "PLA Matte", "PLA Metal", "PLA Silk", "PLA Silk+",
            "PLA Sparkle", "PLA Tough", "PLA Tough+", "PLA Translucent",
            "PLA Wood", "PLA-CF", "PLA Pure", "PPA-CF",
            "PPA-GF", "PPS-CF", "PVA", "Support for ABS",
            "Support For PA PET", "Support For PLA", "Support For PLA-PETG", "Support G",
            "Support W", "TPU 85A", "TPU 90A", "TPU 95A",
            "TPU 95A HF", "TPU for AMS"
        ),
        "Creality" to listOf(
            "PETG", "PLA", "PA-CF", "PETG-GF",
            "PETG-CF", "PC", "ASA", "TPU",
            "PLA-CF", "PA", "ABS"
        ),
        "Generic" to listOf(
            "PCTG", "PP-CF", "PP-GF", "PA-GF",
            "PETG-GF", "ASA-CF", "TPU", "PA-CF",
            "PLA", "PA", "PETG-CF", "ASA",
            "PC", "PET", "PP", "PPS-CF",
            "PPS", "PET-CF", "HIPS", "PVA",
            "BVOH", "PLA-CF", "ABS", "PETG"
        ),
        "Polymaker" to listOf(
            "PLA"
        ),
        "eSUN" to listOf(
            "ASA", "ABS", "PET", "PETG",
            "PLA-CF", "PLA"
        ),
        "Snapmaker" to listOf(
            "PLA", "PLA Basic", "PLA Matte", "PLA SnapSpeed",
            "PLA Silk", "PETG", "PETG Basic", "PETG Matte",
            "PETG SnapSpeed", "PETG HF", "ABS", "TPU",
            "TPU 95A", "TPU 95A HF", "PVA", "PVA Support"
        ),
    )
}
