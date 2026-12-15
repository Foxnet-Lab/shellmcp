package com.shellbox.mcp

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.security.SecureRandom

/**
 * Persistent bearer token for the MCP server.
 *
 * First access generates a random token and stores it in app-private
 * SharedPreferences. [generate] rotates it (existing clients get 401 until
 * they use the new value). Tokens are 24 random bytes -> 32-char base64url.
 */
object TokenStore {

    private const val PREFS = "shellmcp"
    private const val KEY = "bearer_token"
    private val rng = SecureRandom()

    /** Existing token, or a freshly generated one on first run. */
    fun token(context: Context): String =
        prefs(context).getString(KEY, null) ?: generate(context)

    /** Rotate: generate a new random token and persist it. */
    fun generate(context: Context): String {
        val bytes = ByteArray(24)
        synchronized(rng) { rng.nextBytes(bytes) }
        val token = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        prefs(context).edit().putString(KEY, token).apply()
        return token
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}