package com.componentvault.android.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.componentvault.android.R

internal enum class SettingsSection {
    Sync,
    ImportAndOcr,
    QuotePricing,
    App,
    Feedback,
    About,
}

@Composable
internal fun SettingsSection.title(strings: ComponentVaultStrings): String = when (this) {
    SettingsSection.Sync -> strings.settings.connectionTitle
    SettingsSection.ImportAndOcr -> strings.settings.importPreferencesTitle
    SettingsSection.QuotePricing -> "3D 打印报价参数"
    SettingsSection.App -> strings.settings.languageTitle
    SettingsSection.Feedback -> stringResource(R.string.feedback_title)
    SettingsSection.About -> strings.settings.aboutTitle
}

@Composable
internal fun SettingsSection.supporting(strings: ComponentVaultStrings): String = when (this) {
    SettingsSection.Sync -> strings.settings.connectionSubtitle
    SettingsSection.ImportAndOcr -> strings.settings.importPreferencesSubtitle
    SettingsSection.QuotePricing -> "设置材料单价、打印机功率、喷嘴倍率、时间倍率及报价成本参数。"
    SettingsSection.App -> strings.settings.languageSubtitle
    SettingsSection.Feedback -> stringResource(R.string.feedback_section_supporting)
    SettingsSection.About -> strings.settings.aboutSubtitle
}
