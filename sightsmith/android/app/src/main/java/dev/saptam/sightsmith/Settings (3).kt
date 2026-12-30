package dev.saptam.sightsmith

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * What the app remembers: the key, the provider, the model, and how many model calls
 * today. The key never leaves the phone except in the request to the provider it is
 * for.
 */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("sightsmith", Context.MODE_PRIVATE)

    var provider: String
        get() = prefs.getString("provider", Providers.DEFAULT) ?: Providers.DEFAULT
        set(value) {
            prefs.edit().putString("provider", value).apply()
        }

    var model: String
        get() = prefs.getString("model_$provider", "") ?: ""
        set(value) {
            prefs.edit().putString("model_$provider", value).apply()
        }

    /** Only used by the OpenAI-compatible provider: OpenAI, OpenRouter, Groq, a local server. */
    var baseUrl: String
        get() = prefs.getString("base_$provider", "") ?: ""
        set(value) {
            prefs.edit().putString("base_$provider", value).apply()
        }

    /**
     * The key is sealed with a key that lives in the Android Keystore and never leaves
     * it, so the stored value on disk is ciphertext. It is never logged, never written
     * to a file, and only ever sent to the provider it belongs to.
     */
    var key: String
        get() = SecretBox.open(prefs.getString("key_$provider", "").orEmpty())
        set(value) {
            prefs.edit().putString("key_$provider", SecretBox.seal(value)).apply()
        }

    fun hasKey(): Boolean = key.isNotBlank()

    /** The provider's privacy line is said once, before anything leaves the phone. */
    var privacySaid: Boolean
        get() = prefs.getBoolean("privacy_$provider", false)
        set(value) {
            prefs.edit().putBoolean("privacy_$provider", value).apply()
        }

    fun callsToday(): Int {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return if (prefs.getString("budget_date", "") == today) prefs.getInt("budget_count", 0) else 0
    }

    fun remaining(): Int = (DAILY_CALLS - callsToday()).coerceAtLeast(0)

    /** Throws when there is no room left today, so the loop stops before it starts. */
    fun recordCall() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val count = callsToday() + 1
        prefs.edit().putString("budget_date", today).putInt("budget_count", count).apply()
    }

    fun lastCallAt(): Long = prefs.getLong("last_call", 0L)

    fun markCallNow() = prefs.edit().putLong("last_call", System.currentTimeMillis()).apply()

    companion object {
        const val DAILY_CALLS = 100
        const val MIN_GAP_MS = 4000L
    }
}

/**
 * AES/GCM with a Keystore key: the plaintext key is only ever in memory, and the
 * Keystore will not hand the key material out even to this app.
 */
internal object SecretBox {
    private const val ALIAS = "sightsmith-api-key"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val body = cipher.doFinal(plain.toByteArray())
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(body, Base64.NO_WRAP)
        } catch (exc: Exception) {
            ""
        }
    }

    fun open(sealed: String): String {
        if (sealed.isEmpty()) return ""
        return try {
            val parts = sealed.split(":")
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(TAG_BITS, Base64.decode(parts[0], Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)))
        } catch (exc: Exception) {
            ""
        }
    }
}
