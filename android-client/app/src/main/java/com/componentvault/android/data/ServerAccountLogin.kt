package com.componentvault.android.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Exchanges account credentials for a revocable per-device token. */
object ServerAccountLogin {
    fun issueDeviceToken(baseUrl: String, username: String, password: String): String {
        require(baseUrl.isNotBlank()) { "请先填写服务器地址。" }
        require(username.isNotBlank() && password.isNotBlank()) { "请输入账户名和密码。" }
        val normalized = baseUrl.trim().trimEnd('/')
        val connection = (URL("$normalized/auth/device-token").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            val body = JSONObject().apply {
                put("username", username.trim())
                put("password", password)
                put("device_name", "Component Vault Android")
            }.toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(response) }.getOrNull()
            if (status !in 200..299) {
                throw IllegalStateException(json?.optString("detail")?.takeIf { it.isNotBlank() }
                    ?: "账户登录失败（HTTP $status）。")
            }
            return json?.optString("api_token")?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("服务器未返回设备凭据，请检查服务器版本。")
        } finally {
            connection.disconnect()
        }
    }
}
