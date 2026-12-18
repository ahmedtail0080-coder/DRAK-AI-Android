package com.drak.ai.data

import android.content.Context
import com.drak.ai.security.KeystoreCrypto

/**
 * API keys, encrypted with an Android Keystore AES-GCM key, stored in app-private preferences.
 * Excluded from OS backup (allowBackup=false) and never written to logs, exports or git.
 */
class KeyStore(context: Context, private val crypto: KeystoreCrypto = KeystoreCrypto()) {
    private val prefs = context.getSharedPreferences("drak_secure_v2", Context.MODE_PRIVATE)

    private fun getSecret(k: String): String = prefs.getString(k, null)?.let { crypto.decrypt(it) } ?: ""
    private fun putSecret(k: String, v: String) {
        val e = prefs.edit()
        if (v.isBlank()) e.remove(k) else e.putString(k, crypto.encrypt(v.trim()))
        e.apply()
    }

    var openAiKey: String get() = getSecret("openai"); set(v) = putSecret("openai", v)
    var anthropicKey: String get() = getSecret("anthropic"); set(v) = putSecret("anthropic", v)

    var geminiKey: String get() = getSecret("gemini"); set(v) = putSecret("gemini", v)

    /** Keys of user-added (OpenAI-compatible) providers, one secret per provider id. */
    fun providerKey(id: String): String = getSecret("pk_$id")
    fun setProviderKey(id: String, v: String) = putSecret("pk_$id", v)

    /** Auth token of an MCP server (never in backups/logs). */
    fun mcpToken(id: String): String = getSecret("mcp_$id")
    fun setMcpToken(id: String, v: String) = putSecret("mcp_$id", v)

    val hasOpenAi get() = openAiKey.isNotBlank()
    val hasAnthropic get() = anthropicKey.isNotBlank()
    val hasGemini get() = geminiKey.isNotBlank()
    /** At least one provider can be used. */
    val ready get() = hasOpenAi || hasAnthropic || hasGemini

    /** Removes every stored key (built-in and custom providers) and the Keystore master key. */
    fun deleteAllKeys() {
        val e = prefs.edit()
        prefs.all.keys.filter { it == "openai" || it == "anthropic" || it == "gemini" || it.startsWith("pk_") }.forEach { e.remove(it) }
        e.apply()
        crypto.deleteKey()
    }
}
