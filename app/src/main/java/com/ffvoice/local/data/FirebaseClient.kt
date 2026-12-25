package com.ffvoice.local.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Lightweight Firebase Realtime Database REST client for Tomioka VOiz.
 * Database URL matches google-services.json (project: tomioka-voiz-1eb44).
 */
object FirebaseClient {

    private const val DB_URL = "https://tomioka-voiz-1eb44-default-rtdb.firebaseio.com"
    private const val PREFS = "tomioka_auth"
    private const val KEY_SAVED = "saved_key"

    data class AppConfig(
        val getKeyEnabled: Boolean = true,
        val getKeyUrl: String = "",
        val youtubeUrl: String = "",
        val telegramUrl: String = "",
        val welcomeEnabled: Boolean = false,
        val welcomeTitle: String = "",
        val welcomeMessage: String = "",
        val welcomeButtonText: String = "Join Telegram",
        val welcomeButtonUrl: String = "",
        val noticeEnabled: Boolean = false,
        val noticeTitle: String = "",
        val noticeMessage: String = "",
        val noticeButtonText: String = "",
        val noticeButtonUrl: String = "",
        val forceUpdateEnabled: Boolean = false,
        val latestVersionCode: Int = 0,
        val latestVersionName: String = "",
        val updateMessage: String = "",
        val updateUrl: String = ""
    )

    sealed class KeyResult {
        data class Valid(val key: String, val note: String, val expiresAt: Long) : KeyResult()
        data class Invalid(val reasonEn: String, val reasonBn: String) : KeyResult()
        data class NetworkError(val message: String) : KeyResult()
    }

    @Volatile var lastConfig: AppConfig? = null

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun getSavedKey(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SAVED, "") ?: ""

    fun saveKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SAVED, key).apply()
    }

    fun clearSavedKey(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_SAVED).apply()
    }

    fun deviceId(context: Context): String {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "unknown" }
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest("tomioka|$raw".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
    }

    fun fetchConfig(): Result<AppConfig> = runCatching {
        val body = httpGet("$DB_URL/config.json")
        val cfg = if (body == "null" || body.isBlank()) {
            AppConfig()
        } else {
            val j = JSONObject(body)
            AppConfig(
                getKeyEnabled = j.optBoolean("getKeyEnabled", true),
                getKeyUrl = j.optString("getKeyUrl", ""),
                youtubeUrl = j.optString("youtubeUrl", ""),
                telegramUrl = j.optString("telegramUrl", ""),
                welcomeEnabled = j.optBoolean("welcomeEnabled", false),
                welcomeTitle = j.optString("welcomeTitle", ""),
                welcomeMessage = j.optString("welcomeMessage", ""),
                welcomeButtonText = j.optString("welcomeButtonText", "Join Telegram"),
                welcomeButtonUrl = j.optString("welcomeButtonUrl", ""),
                noticeEnabled = j.optBoolean("noticeEnabled", false),
                noticeTitle = j.optString("noticeTitle", ""),
                noticeMessage = j.optString("noticeMessage", ""),
                noticeButtonText = j.optString("noticeButtonText", ""),
                noticeButtonUrl = j.optString("noticeButtonUrl", ""),
                forceUpdateEnabled = j.optBoolean("forceUpdateEnabled", false),
                latestVersionCode = j.optInt("latestVersionCode", 0),
                latestVersionName = j.optString("latestVersionName", ""),
                updateMessage = j.optString("updateMessage", ""),
                updateUrl = j.optString("updateUrl", "")
            )
        }
        lastConfig = cfg
        cfg
    }

    fun verifyKey(context: Context, rawKey: String): KeyResult {
        val key = rawKey.trim().uppercase()
        if (!key.matches(Regex("^TOMIOKA-[A-Z0-9]{6}$"))) {
            return KeyResult.Invalid(
                "Invalid key format. Expected: TOMIOKA-XXXXXX",
                "কী ফরম্যাট ভুল। সঠিক ফরম্যাট: TOMIOKA-XXXXXX"
            )
        }

        return try {
            val encoded = URLEncoder.encode(key, "UTF-8")
            val body = httpGet("$DB_URL/keys/$encoded.json")
            if (body == "null" || body.isBlank()) {
                return KeyResult.Invalid(
                    "Key not found. Please check or get a new key.",
                    "কী পাওয়া যায়নি। যাচাই করুন অথবা নতুন কী নিন।"
                )
            }
            val j = JSONObject(body)
            val enabled = j.optBoolean("enabled", false)
            if (!enabled) {
                return KeyResult.Invalid(
                    "This key has been disabled by Admin.",
                    "অ্যাডমিন এই কী-টি বন্ধ করে দিয়েছেন।"
                )
            }
            val expiresAt = j.optLong("expiresAt", 0L)
            if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) {
                return KeyResult.Invalid(
                    "This key has expired.",
                    "এই কী-এর মেয়াদ শেষ হয়ে গেছে।"
                )
            }

            val lockDevice = j.optBoolean("lockDevice", true)
            val savedDevice = j.optString("deviceId", "")
            val myDevice = deviceId(context)

            if (lockDevice) {
                if (savedDevice.isNotEmpty() && savedDevice != myDevice) {
                    return KeyResult.Invalid(
                        "This key is already bound to another device.",
                        "এই কী অন্য একটি ডিভাইসে লক করা আছে।"
                    )
                }
                if (savedDevice.isEmpty()) {
                    runCatching {
                        httpPut("$DB_URL/keys/$encoded/deviceId.json", "\"$myDevice\"")
                    }
                }
            }

            saveKey(context, key)
            KeyResult.Valid(key, j.optString("note", ""), expiresAt)
        } catch (t: Throwable) {
            KeyResult.NetworkError(t.message ?: "Network error")
        }
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 9000
            readTimeout = 9000
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            text
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPut(urlStr: String, jsonBody: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = 9000
            readTimeout = 9000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(jsonBody)
                it.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        } finally {
            conn.disconnect()
        }
    }
}
