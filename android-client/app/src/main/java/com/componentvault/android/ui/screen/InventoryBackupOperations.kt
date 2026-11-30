package com.componentvault.android.ui.screen

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import com.componentvault.android.data.InventoryRepository
import com.componentvault.android.data.InventoryWorkbookCodec
import com.componentvault.android.model.OperationResult
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Owns the document URI transfer and delegates workbook semantics to the repository. */
internal class InventoryBackupOperations(
    private val application: Application,
    private val repository: InventoryRepository,
) {
    suspend fun export(uri: Uri) {
        val bytes = repository.exportInventoryWorkbook()
        withContext(Dispatchers.IO) {
            application.contentResolver.openOutputStream(uri, "w")!!.use { it.write(bytes) }
        }
    }

    suspend fun displayName(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val columns = arrayOf(OpenableColumns.DISPLAY_NAME)
            application.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex)?.takeIf(String::isNotBlank)
                else null
            }
        }.getOrNull()
    }

    suspend fun preview(uri: Uri): InventoryRepository.WorkbookPreview {
        val bytes = withContext(Dispatchers.IO) {
            application.contentResolver.openInputStream(uri)!!.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total = Math.addExact(total, count)
                    require(total <= InventoryWorkbookCodec.MAX_FILE_BYTES) { "备份文件超过 50 MiB。" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }
        return repository.previewInventoryWorkbook(bytes)
    }

    suspend fun restore(preview: InventoryRepository.WorkbookPreview): OperationResult =
        repository.restoreInventoryWorkbook(preview)
}
