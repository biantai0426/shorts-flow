package com.shortsflow.app.data.auth

import android.content.Context
import android.webkit.CookieManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

data class AuthState(
    val isLoggedIn: Boolean = false,
    val accountName: String = "",
    val accountHandle: String = "",
    val accountAvatarUrl: String = ""
)

/**
 * Persists YouTube WebView cookies locally (MODE_PRIVATE) and generates
 * InnerTube SAPISIDHASH Authorization headers for authenticated requests.
 */
class AuthCookieStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _authState = MutableStateFlow(readState())
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    val isLoggedIn: Boolean
        get() = _authState.value.isLoggedIn

    fun getCookieHeader(): String? = prefs.getString(KEY_COOKIE_HEADER, null)?.takeIf { it.isNotBlank() }

    fun getSapisid(): String? = prefs.getString(KEY_SAPISID, null)?.takeIf { it.isNotBlank() }

    fun buildAuthorizationHeader(origin: String = YOUTUBE_ORIGIN): String? {
        val sapisid = getSapisid() ?: return null
        return generateSapisidHash(sapisid = sapisid, origin = origin)
    }

    fun saveCookies(
        cookieHeader: String,
        accountName: String = "",
        accountHandle: String = "",
        accountAvatarUrl: String = ""
    ): Boolean {
        val sapisid = extractSapisidFromCookieHeader(cookieHeader) ?: return false
        prefs.edit()
            .putString(KEY_COOKIE_HEADER, cookieHeader)
            .putString(KEY_SAPISID, sapisid)
            .putString(KEY_ACCOUNT_NAME, accountName)
            .putString(KEY_ACCOUNT_HANDLE, accountHandle)
            .putString(KEY_ACCOUNT_AVATAR, accountAvatarUrl)
            .apply()
        _authState.value = readState()
        return true
    }

    fun updateAccountProfile(name: String, handle: String, avatarUrl: String) {
        if (!isLoggedIn) return
        prefs.edit()
            .putString(KEY_ACCOUNT_NAME, name)
            .putString(KEY_ACCOUNT_HANDLE, handle)
            .putString(KEY_ACCOUNT_AVATAR, avatarUrl)
            .apply()
        _authState.value = readState()
    }

    fun logout() {
        prefs.edit().clear().apply()
        runCatching {
            val manager = CookieManager.getInstance()
            manager.removeAllCookies(null)
            manager.flush()
        }
        _authState.value = AuthState()
    }

    private fun readState(): AuthState {
        val cookie = prefs.getString(KEY_COOKIE_HEADER, null)
        val sapisid = prefs.getString(KEY_SAPISID, null)
        val loggedIn = !cookie.isNullOrBlank() && !sapisid.isNullOrBlank()
        return AuthState(
            isLoggedIn = loggedIn,
            accountName = prefs.getString(KEY_ACCOUNT_NAME, "").orEmpty(),
            accountHandle = prefs.getString(KEY_ACCOUNT_HANDLE, "").orEmpty(),
            accountAvatarUrl = prefs.getString(KEY_ACCOUNT_AVATAR, "").orEmpty()
        )
    }

    companion object {
        private const val PREFS_NAME = "shorts_flow_youtube_auth"
        private const val KEY_COOKIE_HEADER = "cookie_header"
        private const val KEY_SAPISID = "sapisid"
        private const val KEY_ACCOUNT_NAME = "account_name"
        private const val KEY_ACCOUNT_HANDLE = "account_handle"
        private const val KEY_ACCOUNT_AVATAR = "account_avatar"
        const val YOUTUBE_ORIGIN = "https://www.youtube.com"

        /**
         * Extracts SAPISID (or __Secure-3PAPISID fallback) from a standard Cookie header string.
         */
        fun extractSapisidFromCookieHeader(cookieHeader: String?): String? {
            if (cookieHeader.isNullOrBlank()) return null
            val cookies = LinkedHashMap<String, String>()
            cookieHeader.split(";").forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val key = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) {
                        cookies[key] = value
                    }
                }
            }
            return cookies["SAPISID"]
                ?: cookies["__Secure-3PAPISID"]
                ?: cookies["__Secure-1PAPISID"]
        }

        /**
         * Computes YouTube InnerTube Authorization header:
         * SAPISIDHASH <timestampSeconds>_<sha1("$timestampSeconds $sapisid $origin")>
         */
        fun generateSapisidHash(
            sapisid: String,
            origin: String = YOUTUBE_ORIGIN,
            timestampSeconds: Long = System.currentTimeMillis() / 1000L
        ): String {
            val input = "$timestampSeconds $sapisid $origin"
            val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
            val hex = buildString(digest.size * 2) {
                for (b in digest) {
                    append(String.format("%02x", b))
                }
            }
            return "SAPISIDHASH ${timestampSeconds}_$hex"
        }
    }
}
