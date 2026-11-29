@file:Suppress("DEPRECATION")

package com.nodaysidle.reverseuno.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

enum class Secret(val prefKey: String, val label: String) {
    DEEPGRAM("deepgram_api_key", "Deepgram"),
    MISTRAL("mistral_api_key", "Mistral"),
}

/**
 * API keys live only here: EncryptedSharedPreferences backed by an Android Keystore master key.
 *
 * Keystore initialization and decryption are warmed up asynchronously on [ioExecutor] and cached
 * in memory so Compose UI never blocks the main thread on Binder IPC.
 */
object KeyVault {
    private const val FILE = "reverseuno_keys"
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "reverseuno-keyvault-io").apply { isDaemon = true }
    }
    private val cache = ConcurrentHashMap<Secret, String>()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> get() = _version

    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var warmed = false

    /** Warms up Keystore + EncryptedSharedPreferences off the main thread. */
    fun warmupAsync(context: Context) {
        if (warmed) return
        val appContext = context.applicationContext
        ioExecutor.execute {
            val sp = open(appContext)
            for (secret in Secret.entries) {
                cache[secret] = sp.getString(secret.prefKey, "").orEmpty()
            }
            warmed = true
            _version.value += 1
        }
    }

    /** Non-blocking read for Compose UI; triggers async warmup if not yet loaded. */
    fun getCached(context: Context, secret: Secret): String {
        if (!warmed) warmupAsync(context)
        return cache[secret].orEmpty()
    }

    fun get(context: Context, secret: Secret): String {
        cache[secret]?.let { if (warmed) return it }
        val value = open(context).getString(secret.prefKey, "").orEmpty()
        cache[secret] = value
        return value
    }

    fun set(context: Context, secret: Secret, value: String) {
        val trimmed = value.trim()
        cache[secret] = trimmed
        warmed = true
        _version.value += 1
        val appContext = context.applicationContext
        ioExecutor.execute {
            open(appContext).edit().putString(secret.prefKey, trimmed).apply()
        }
    }

    private fun open(context: Context): SharedPreferences = prefs ?: synchronized(this) {
        prefs ?: create(context.applicationContext).also { prefs = it }
    }

    private fun create(context: Context): SharedPreferences = runCatching { build(context) }
        .getOrElse {
            // Keystore master key lost (e.g. data restored onto a new device): start empty rather than crash.
            context.deleteSharedPreferences(FILE)
            build(context)
        }

    private fun build(context: Context): SharedPreferences = EncryptedSharedPreferences.create(
        context,
        FILE,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
}
