package com.componentvault.android.data

import android.content.Context
import com.componentvault.android.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Exchanges account credentials for a revocable per-device token. */
object ServerAccountLogin {
    fun issueDeviceToken(context: Context, baseUrl: String, username: String, password: String): String {
        require(baseUrl.isNotBlank()) { context.getString(R.string.settings_account_server_required) }
        require(username.isNotBlank() && password.isNotBlank()) {
            context.getString(R.string.settings_account_credentials_required)
        }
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
                    ?: context.getString(R.string.settings_account_login_http_failed, status))
            }
            return json?.optString("api_token")?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException(context.getString(R.string.settings_account_device_token_missing))
        } finally {
            connection.disconnect()
        }
    }
}
