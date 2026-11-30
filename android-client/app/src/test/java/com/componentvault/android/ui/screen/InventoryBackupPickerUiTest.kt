package com.componentvault.android.ui.screen

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InventoryBackupPickerUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun openBackup() {
        val context: Application = RuntimeEnvironment.getApplication()
        val model = InventoryViewModel(context)
        compose.setContent {
            MaterialTheme {
                InventoryBackupScreen(model, onDismiss = {})
            }
        }
    }

    private fun assertUnknownMimePackCanBeSelected() {
        val intent = assertNotNull(shadowOf(compose.activity).nextStartedActivity)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        // Unknown .pack extensions can be octet-stream, vendor-specific, or untyped.
        // A ZIP-only MIME filter prevents those existing backups from appearing.
        assertEquals("*/*", intent.type)
        val filters = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)
        assertTrue(filters.isNullOrEmpty() || "*/*" in filters)
    }

    @Test fun mergeImportAcceptsPackFilesWithUnknownMime() {
        openBackup()
        compose.onNodeWithTag("pack_restore_merge").performScrollTo().performClick()
        compose.onNodeWithText("选择 PACK 并导入").performScrollTo().performClick()
        assertUnknownMimePackCanBeSelected()
    }

    @Test fun fullRestoreAcceptsPackFilesWithUnknownMimeAfterConfirmation() {
        openBackup()
        compose.onNodeWithText("选择 PACK 并导入").performScrollTo().performClick()
        assertEquals(null, shadowOf(compose.activity).nextStartedActivity)
        compose.onNodeWithText("确认完整恢复 PACK？").assertExists()
        compose.onNodeWithText("继续选择文件").performClick()
        assertUnknownMimePackCanBeSelected()
    }
}
