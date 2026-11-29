package com.componentvault.android.model

data class AppPreferences(
    val defaultImportMinStock: Int = 0,
    val syncAfterLocalChanges: Boolean = false,
    val enableLocalAutoRecognition: Boolean = true,
    val preferAggressiveAutoRecognition: Boolean = true,
    val enableLocalImportLearning: Boolean = true,
    val enableServerJlcLookup: Boolean = false,
    val enablePublicJlcLookup: Boolean = true,
    val ocrEngineMode: OcrEngineMode = OcrEngineMode.Auto,
    val appLanguage: AppLanguage = AppLanguage.ZhCn,
)
