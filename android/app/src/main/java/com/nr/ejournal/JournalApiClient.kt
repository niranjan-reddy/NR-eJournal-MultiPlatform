package com.nr.ejournal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class JournalApiClient(context: Context) {
    private val preferences = context.getSharedPreferences("nr_journal", Context.MODE_PRIVATE)
    private val baseUrl = BuildConfig.API_BASE_URL.trimEnd('/')

    fun hasSession(): Boolean = preferences.contains("session_ciphertext")

    fun clearSession() {
        preferences.edit().remove("session_ciphertext").remove("session_iv").remove("email").apply()
    }

    suspend fun authenticate(email: String, password: String, register: Boolean): JSONObject =
        request(
            "POST",
            if (register) "/auth/register" else "/auth/login",
            JSONObject().put("email", email).put("password", password).put("platform", "android"),
            authenticated = false
        ).also { response ->
            val token = response.optString("session_token")
            if (token.isBlank()) error("The journal service did not return a session token.")
            saveToken(token)
            preferences.edit().putString("email", response.getJSONObject("user").getString("email")).apply()
        }

    suspend fun currentUser(): JSONObject = request("GET", "/auth/me")

    suspend fun entries(): List<JournalEntry> {
        val result = requestArray("GET", "/entries")
        return (0 until result.length()).map { index ->
            val item = result.getJSONObject(index)
            val attachments = item.optJSONArray("attachments") ?: JSONArray()
            val files = (0 until attachments.length()).map { fileIndex ->
                val file = attachments.getJSONObject(fileIndex)
                JournalAttachment(
                    name = file.getString("name"),
                    type = file.optString("type", "application/octet-stream"),
                    size = file.getInt("size"),
                    dataUrl = file.getString("dataUrl")
                )
            }
            JournalEntry(
                id = item.getString("id"),
                occurredOn = item.getString("occurredOn"),
                dateEntered = item.getString("dateEntered"),
                subject = item.optString("subject"),
                journal = item.optString("journal"),
                attachments = files
            )
        }
    }

    suspend fun save(entry: JournalEntry) {
        request("PUT", "/entries/${entry.id}", entry.toJson())
    }

    suspend fun delete(id: String) {
        request("DELETE", "/entries/$id")
    }

    suspend fun driveStatus(): JSONObject = request("GET", "/drive/status")

    suspend fun authorize(provider: String): String =
        request("POST", "/oauth/$provider/authorize", JSONObject().put("platform", "android"))
            .getString("authorization_url")

    suspend fun logout() {
        try {
            request("POST", "/auth/logout")
        } finally {
            preferences.edit().remove("session_ciphertext").remove("session_iv").remove("email").apply()
        }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        authenticated: Boolean = true
    ): JSONObject = withContext(Dispatchers.IO) {
        val connection = openConnection(method, path, body, authenticated)
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull()
                throw JournalApiException(status, detail?.takeIf { it.isNotBlank() } ?: "Journal API request failed ($status).")
            }
            if (status == HttpURLConnection.HTTP_NO_CONTENT || text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun requestArray(method: String, path: String): JSONArray = withContext(Dispatchers.IO) {
        val connection = openConnection(method, path, null, true)
        try {
            val status = connection.responseCode
            val text = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull()
                throw JournalApiException(status, detail?.takeIf { it.isNotBlank() } ?: "Journal API request failed ($status).")
            }
            JSONArray(text)
        } finally {
            connection.disconnect()
        }
    }

    class JournalApiException(val statusCode: Int, message: String) : IllegalStateException(message)

    private fun openConnection(method: String, path: String, body: JSONObject?, authenticated: Boolean): HttpURLConnection {
        val connection = URL("$baseUrl$path").openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 45_000
        connection.setRequestProperty("Accept", "application/json")
        if (authenticated) connection.setRequestProperty("Authorization", "Bearer ${loadToken()}")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
        }
        return connection
    }

    private fun saveToken(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(token.toByteArray(StandardCharsets.UTF_8))
        preferences.edit()
            .putString("session_ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("session_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun loadToken(): String {
        val ciphertext = preferences.getString("session_ciphertext", null) ?: error("Log in to continue.")
        val iv = preferences.getString("session_iv", null) ?: error("Saved session is invalid. Log in again.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
        )
        return String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), StandardCharsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "nr-ejournal-session"
    }
}

private fun JournalEntry.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("occurredOn", occurredOn)
    .put("dateEntered", dateEntered)
    .put("subject", subject)
    .put("journal", journal)
    .put("attachments", JSONArray().also { array -> attachments.forEach { array.put(it.toJson()) } })

private fun JournalAttachment.toJson(): JSONObject = JSONObject()
    .put("name", name)
    .put("type", type)
    .put("size", size)
    .put("dataUrl", dataUrl)
