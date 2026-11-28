package com.componentvault.android.ui.screen

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Transfers the account-wide PACK snapshot through the configured Component Vault API. */
internal class InventoryPackRemoteOperations(private val context: Context) {
    fun export(uri: Uri, baseUrl: String, apiToken: String) {
        val connection = openConnection(baseUrl, apiToken, "/admin-api/backup/pack", "GET")
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException(readError(connection))
            val mime = connection.contentType.orEmpty()
            require(mime.contains("application/vnd.component-vault.pack+zip") || mime.contains("application/zip")) {
                "服务端返回的文件类型不正确，未写入备份文件。"
            }
            val output = context.contentResolver.openOutputStream(uri, "w")
                ?: throw IllegalStateException("无法创建备份文件。")
            connection.inputStream.use { input ->
                output.use { destination ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_PACK_BYTES) { "PACK 文件超过 128 MiB 限制。" }
                        destination.write(buffer, 0, count)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    fun restore(uri: Uri, baseUrl: String, apiToken: String, mode: String): String {
        require(mode == "merge" || mode == "replace") { "不支持的 PACK 导入模式。" }
        val payload = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_PACK_BYTES) { "PACK 文件超过 128 MiB 限制。" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: throw IllegalStateException("无法读取所选 PACK 文件。")
        require(payload.size >= 4 && payload[0] == 0x50.toByte() && payload[1] == 0x4b.toByte()) {
            "所选文件不是有效的 ZIP/PACK 文件。"
        }

        val boundary = "----ComponentVaultPackBoundary${System.nanoTime()}"
        val connection = openConnection(baseUrl, apiToken, "/admin-api/backup/pack/import?mode=$mode", "POST").apply {
            doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            connection.outputStream.use { output ->
                output.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
                output.write("Content-Disposition: form-data; name=\"file\"; filename=\"component-vault.pack\"\r\n".toByteArray(Charsets.UTF_8))
                output.write("Content-Type: application/vnd.component-vault.pack+zip\r\n\r\n".toByteArray(Charsets.UTF_8))
                output.write(payload)
                output.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IllegalStateException(response.ifBlank { "PACK 导入失败，HTTP $status。" })
            return response
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(baseUrl: String, apiToken: String, path: String, method: String): HttpURLConnection {
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) { "请先在同步设置中配置有效的服务器地址。" }
        require(apiToken.isNotBlank()) { "请先在同步设置中配置 API Token。" }
        val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 120_000
        connection.setRequestProperty("Authorization", "Bearer $apiToken")
        connection.setRequestProperty("Accept", "application/json, application/zip")
        return connection
    }

    private fun readError(connection: HttpURLConnection): String =
        connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?.takeIf(String::isNotBlank) ?: "PACK 下载失败，HTTP ${connection.responseCode}。"

    private companion object {
        const val MAX_PACK_BYTES = 128L * 1024L * 1024L
    }
}
