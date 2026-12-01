package com.componentvault.android.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.componentvault.android.R
import com.componentvault.android.data.AppearanceAccent
import com.componentvault.android.data.AppearanceMode
import com.componentvault.android.data.AppearancePreferences
import com.componentvault.android.data.UpdateChannel
import com.componentvault.android.data.UpdatePreferences
import com.componentvault.android.model.AppLanguage
import com.componentvault.android.model.AppPreferences
import com.componentvault.android.model.ImportLearningSummary
import com.componentvault.android.model.OperationResult
import com.componentvault.android.model.StorageLocationRecord
import com.componentvault.android.model.SyncConfiguration
import com.componentvault.android.ui.screen.preview.CompactPreviewLayout
import com.componentvault.android.ui.screen.preview.ExpandedPreviewLayout
import com.componentvault.android.ui.theme.LocalAppearance
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsDraftUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun savingLanguagePreservesOtherDraftsAndDoesNotSaveConnection() {
        val context = RuntimeEnvironment.getApplication()
        val original = AppPreferences(defaultImportMinStock = 12, appLanguage = AppLanguage.ZhCn)
        val preferences = mutableStateOf(original)
        val section = mutableStateOf(SettingsSection.Sync)
        var syncSaves = 0

        compose.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    SettingsContent(
                        contentPadding = PaddingValues(),
                        syncConfiguration = SyncConfiguration("device", "https://saved.example", "", false, "", ""),
                        appPreferences = preferences.value,
                        importLearningSummary = ImportLearningSummary(),
                        isBusy = false, statusMessage = "", layoutMode = CompactPreviewLayout,
                        selectedSection = section.value, onSelectSection = { section.value = requireNotNull(it) },
                        onSaveSyncSettings = { _, _, _, _ -> syncSaves++ },
                        onSaveAppPreferences = { preferences.value = it },
                        onTestConnection = { _, _, _, _ -> }, onSyncNow = {},
                        onClearImportLearningMappings = {},
                    )
                }
            }
        }
        val details = compose.onNodeWithTag("settings_detail_list")
        details.performScrollToNode(hasTestTag("primary-server-url"))
        compose.onNodeWithTag("primary-server-url").performTextReplacement("https://draft.example")
        compose.runOnIdle { section.value = SettingsSection.ImportAndOcr }
        details.performScrollToNode(hasTestTag("import-min-stock"))
        compose.onNodeWithTag("import-min-stock").performTextReplacement("invalid")
        compose.runOnIdle { section.value = SettingsSection.App }
        compose.onNodeWithTag("settings_language_English").performClick()
        val save = context.getString(R.string.action_save_settings)
        details.performScrollToNode(hasText(save))
        compose.onNodeWithText(save).performClick()

        compose.runOnIdle {
            assertEquals(original.copy(appLanguage = AppLanguage.English), preferences.value)
            assertEquals(0, syncSaves)
            section.value = SettingsSection.ImportAndOcr
        }
        details.performScrollToNode(hasTestTag("import-min-stock"))
        compose.onNodeWithTag("import-min-stock").assert(hasText("invalid"))
        compose.runOnIdle { section.value = SettingsSection.Sync }
        details.performScrollToNode(hasTestTag("primary-server-url"))
        compose.onNodeWithTag("primary-server-url").assert(hasText("https://draft.example"))
    }

    @Test
    fun defaultImportLocationSearchDistinguishesIdenticalNames() {
        val value = mutableStateOf("")
        val locations = listOf(
            StorageLocationRecord("SHELF-A", "Same shelf", "now"),
            StorageLocationRecord("SHELF-B", "Same shelf", "now"),
        )
        compose.setContent {
            MaterialTheme {
                DefaultImportLocationSetting(locations, value.value, "SHELF-A") { value.value = it }
            }
        }
        compose.onNodeWithTag("import-default-location").performClick()
        compose.onNodeWithTag("import-location-SHELF-A").assert(hasText("SHELF-A"))
        compose.onNodeWithTag("import-location-SHELF-B").assert(hasText("SHELF-B"))
        compose.onNodeWithTag("import-location-search").performTextReplacement("shelf-b")
        compose.onNodeWithTag("import-location-SHELF-A").assertDoesNotExist()
        compose.onNodeWithTag("import-location-SHELF-B").performClick()
        compose.onNodeWithTag("import-default-location").assert(hasText("Same shelf (SHELF-B)"))
        compose.runOnIdle { assertEquals("SHELF-B", value.value) }
    }

    @Test
    fun groupListShowsLoadedLocalCountAndCurrentSettings() {
        val context: Application = RuntimeEnvironment.getApplication()
        val count = mutableStateOf<Int?>(null)
        val configuration = mutableStateOf(SyncConfiguration("device", "", "", false, "", ""))
        val preferences = mutableStateOf(AppPreferences(appLanguage = AppLanguage.English))
        val appearance = mutableStateOf(AppearancePreferences(AppearanceMode.System, AppearanceAccent.Teal))
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalAppearance provides appearance.value) {
                    ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                        SettingsContent(
                            contentPadding = PaddingValues(),
                            syncConfiguration = configuration.value,
                            appPreferences = preferences.value,
                            importLearningSummary = ImportLearningSummary(),
                            isBusy = false, statusMessage = "", layoutMode = CompactPreviewLayout,
                            selectedSection = null, onSelectSection = {},
                            onSaveSyncSettings = { _, _, _, _ -> }, onSaveAppPreferences = {},
                            onTestConnection = { _, _, _, _ -> }, onSyncNow = {},
                            onClearImportLearningMappings = {},
                            localComponentCount = count.value,
                        )
                    }
                }
            }
        }
        val warehouse = compose.onNodeWithTag("settings_local_warehouse")
        warehouse.assert(hasText(context.getString(R.string.appearance_local_loading), substring = true))
            .assertIsDisplayed()
        compose.runOnIdle { count.value = 0 }
        warehouse.assert(hasText(context.getString(R.string.appearance_local_components, 0), substring = true))
        compose.runOnIdle { count.value = 37 }
        warehouse.assert(hasText(context.getString(R.string.appearance_local_components, 37), substring = true))
        val syncRow = compose.onNodeWithTag("settings_group_Sync")
        val appearanceRow = compose.onNodeWithTag("settings_group_Appearance")
        assertTrue(syncRow.getUnclippedBoundsInRoot().top < appearanceRow.getUnclippedBoundsInRoot().top)
        val groups = compose.onNodeWithTag("settings_group_list")
        groups.performScrollToNode(hasTestTag("settings_group_Appearance"))
        compose.onNodeWithTag("settings_group_Appearance")
            .assertHeightIsAtLeast(60.dp)
            .assert(hasText(context.getString(R.string.appearance_system)))
        groups.performScrollToNode(hasTestTag("settings_group_App"))
        compose.onNodeWithTag("settings_group_App").assert(hasText("English"))
        groups.performScrollToNode(hasTestTag("settings_group_Sync"))
        compose.onNodeWithTag("settings_group_Sync")
            .assert(hasText(context.getString(R.string.appearance_sync_not_configured)))
        compose.runOnIdle {
            configuration.value = configuration.value.copy(serverBaseUrl = "https://saved.example", apiToken = "saved-token")
            preferences.value = preferences.value.copy(appLanguage = AppLanguage.ZhCn)
            appearance.value = AppearancePreferences(AppearanceMode.Dark, AppearanceAccent.Blue)
        }
        compose.onNodeWithTag("settings_group_Sync")
            .assert(hasText(context.getString(R.string.appearance_sync_configured)))
        groups.performScrollToNode(hasTestTag("settings_group_App"))
        compose.onNodeWithTag("settings_group_App")
            .assert(hasText(context.getString(R.string.appearance_language_chinese)))
        groups.performScrollToNode(hasTestTag("settings_group_Appearance"))
        compose.onNodeWithTag("settings_group_Appearance").assert(hasText(context.getString(R.string.appearance_dark)))
    }

    @Test
    fun startupUpdateSwitchPersistsAndManualCheckStaysAvailable() {
        val context: Application = RuntimeEnvironment.getApplication()
        UpdatePreferences.writeChannel(context, UpdateChannel.Dev)
        val section = mutableStateOf<SettingsSection?>(SettingsSection.About)
        compose.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    SettingsContent(
                        contentPadding = PaddingValues(),
                        syncConfiguration = SyncConfiguration("device", "", "", false, "", ""),
                        appPreferences = AppPreferences(), importLearningSummary = ImportLearningSummary(),
                        isBusy = false, statusMessage = "", layoutMode = CompactPreviewLayout,
                        selectedSection = section.value, onSelectSection = { section.value = it },
                        onSaveSyncSettings = { _, _, _, _ -> }, onSaveAppPreferences = {},
                        onTestConnection = { _, _, _, _ -> }, onSyncNow = {},
                        onClearImportLearningMappings = {},
                    )
                }
            }
        }
        val settingsList = compose.onNodeWithTag("settings_detail_list")
        settingsList.performScrollToNode(isToggleable())
        compose.onNode(isToggleable()).assertIsOn().performClick().assertIsOff()
        compose.runOnIdle {
            assertFalse(UpdatePreferences.showStartupPrompt(context))
            assertEquals(UpdateChannel.Dev, UpdatePreferences.readChannel(context))
            section.value = null
        }
        compose.waitForIdle()
        compose.onNodeWithTag("settings_group_list")
            .performScrollToNode(hasTestTag("settings_group_About"))
        compose.onNodeWithTag("settings_group_About")
            .assert(hasText(context.getString(R.string.appearance_channel_dev)))
        compose.runOnIdle { section.value = SettingsSection.About }
        settingsList.performScrollToNode(isToggleable())
        compose.onNode(isToggleable()).assertIsOff()
        val checkLabel = context.getString(R.string.settings_update_check_action)
        settingsList.performScrollToNode(hasText(checkLabel))
        compose.onNodeWithText(checkLabel).assertIsEnabled()
        val stableLabel = context.getString(R.string.settings_update_channel_stable)
        settingsList.performScrollToNode(hasText(stableLabel))
        compose.onNodeWithText(stableLabel).performClick()
        compose.runOnIdle {
            assertEquals(UpdateChannel.Stable, UpdatePreferences.readChannel(context))
            section.value = null
        }
        compose.onNodeWithTag("settings_group_list")
            .performScrollToNode(hasTestTag("settings_group_About"))
        compose.onNodeWithTag("settings_group_About")
            .assert(hasText(context.getString(R.string.appearance_channel_stable)))
    }

    @Test
    @Config(qualifiers = "w1000dp-h600dp")
    fun limitedHeightSplitPaneCanReachAndSaveSettings() {
        val context: Application = RuntimeEnvironment.getApplication()
        var savedUrl: String? = null
        compose.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    Box(Modifier.requiredSize(840.dp, 280.dp)) {
                        SettingsContent(
                            contentPadding = PaddingValues(),
                            syncConfiguration = SyncConfiguration("device", "https://saved.example", "saved-token", false, "", ""),
                            appPreferences = AppPreferences(), importLearningSummary = ImportLearningSummary(),
                            isBusy = false, statusMessage = "", layoutMode = ExpandedPreviewLayout,
                            selectedSection = SettingsSection.Sync, onSelectSection = {},
                            onSaveSyncSettings = { url, _, _, _ -> savedUrl = url }, onSaveAppPreferences = {},
                            onTestConnection = { _, _, _, _ -> }, onSyncNow = {},
                            onClearImportLearningMappings = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("settings_detail_list").performScrollToNode(hasTestTag("primary-server-url"))
        compose.onNodeWithTag("primary-server-url").performTextReplacement("https://draft.example")
        val saveLabel = context.getString(R.string.action_save_settings)
        compose.onNodeWithTag("settings_detail_list").performScrollToNode(hasText(saveLabel))
        compose.onNodeWithText(saveLabel).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("https://draft.example", savedUrl) }
        val syncLabel = context.getString(R.string.transfer_push)
        compose.onNodeWithTag("settings_detail_list").performScrollToNode(hasText(syncLabel))
        compose.onNodeWithText(syncLabel).assertIsDisplayed()
    }

    @Test
    fun testingEditedUrlDoesNotSaveAndSyncRequiresExplicitSave() {
        val context: Application = RuntimeEnvironment.getApplication()
        var saves = 0
        var tested: Pair<String, String>? = null
        var testedExternal = ""
        var completeTest: ((OperationResult) -> Unit)? = null
        compose.setContent {
            MaterialTheme {
                ProvideComponentVaultStrings(runtimeComponentVaultStrings()) {
                    SettingsContent(
                        contentPadding = PaddingValues(),
                        syncConfiguration = SyncConfiguration("device", "https://saved.example", "saved-token", false, "", ""),
                        appPreferences = AppPreferences(), importLearningSummary = ImportLearningSummary(),
                        isBusy = false, statusMessage = "", layoutMode = CompactPreviewLayout,
                        selectedSection = SettingsSection.Sync, onSelectSection = {},
                        onSaveSyncSettings = { _, _, _, _ -> saves++ }, onSaveAppPreferences = { saves++ },
                        onTestConnection = { url, token, external, complete ->
                            tested = url to token
                            testedExternal = external
                            completeTest = complete
                        },
                        onSyncNow = {},
                        onClearImportLearningMappings = {},
                    )
                }
            }
        }
        val details = compose.onNodeWithTag("settings_detail_list")
        details.performScrollToNode(hasTestTag("primary-server-url"))
        compose.onNodeWithTag("primary-server-url").performTextReplacement("https://draft.example")
        details.performScrollToNode(hasTestTag("external-server-url"))
        compose.onNodeWithTag("external-server-url").performTextReplacement("https://external.example")
        val testLabel = context.getString(R.string.action_test_connection)
        compose.onNodeWithTag("settings_detail_list").performScrollToNode(hasText(testLabel))
        compose.onNodeWithText(testLabel).performClick()
        compose.runOnIdle {
            assertEquals("https://draft.example" to "saved-token", tested)
            assertEquals("https://external.example", testedExternal)
            assertEquals(0, saves)
        }
        val feedback = hasTestTag("settings_connection_feedback")
        details.performScrollToNode(feedback)
        compose.onNodeWithText(context.getString(R.string.v2_sync_testing)).assertIsDisplayed()
        compose.runOnIdle { completeTest!!.invoke(OperationResult(false, "Test endpoint unavailable")) }
        details.performScrollToNode(feedback)
        compose.onNodeWithText("Test endpoint unavailable").assertIsDisplayed()

        details.performScrollToNode(hasText(testLabel))
        compose.onNodeWithText(testLabel).performClick()
        details.performScrollToNode(feedback)
        compose.onNodeWithText(context.getString(R.string.v2_sync_testing)).assertIsDisplayed()
        compose.runOnIdle { completeTest!!.invoke(OperationResult(false, "Test endpoint unavailable")) }
        details.performScrollToNode(feedback)
        compose.onNodeWithText("Test endpoint unavailable").assertIsDisplayed()

        details.performScrollToNode(hasTestTag("primary-server-url"))
        compose.onNodeWithTag("primary-server-url").performTextReplacement("https://updated.example")
        details.performScrollToNode(hasText(testLabel))
        compose.onNodeWithTag("settings_connection_feedback").assertDoesNotExist()
        val syncLabel = context.getString(R.string.transfer_push)
        compose.onNodeWithTag("settings_detail_list").performScrollToNode(hasText(syncLabel))
        compose.onNodeWithText(syncLabel).assertIsNotEnabled()
        val pullLabel = context.getString(R.string.transfer_pull)
        compose.onNodeWithTag("settings_detail_list").performScrollToNode(hasText(pullLabel))
        compose.onNodeWithText(pullLabel).assertIsNotEnabled()
    }
}
