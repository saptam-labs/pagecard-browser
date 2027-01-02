package dev.saptam.sightsmith

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One model endpoint the person added: a known provider or their own server. */
data class ProviderEntry(
    val id: String,
    val label: String,
    val baseUrl: String,
    val model: String
) {
    /** Gemini speaks its own protocol; everything else is OpenAI-compatible. */
    val isGemini: Boolean get() = baseUrl.contains("generativelanguage.googleapis.com")
}

/**
 * What the app remembers: the provider list, one key per entry, and how many model
 * calls today. The keys are sealed with a key that lives in the Android Keystore, so
 * what sits on disk is ciphertext.
 */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("sightsmith", Context.MODE_PRIVATE)

    /** The list the person builds. Seeded once with names, no brand privileged. */
    fun entries(): List<ProviderEntry> {
        val raw = prefs.getString("providers", null)
        if (raw == null) {
            val seeded = PRESETS
            save(seeded)
            // First run: one of them is in use, so the screen does not open on nothing.
            if (activeId().isEmpty()) setActive(seeded.first().id)
            return seeded
        }
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                ProviderEntry(
                    o.optString("id"),
                    o.optString("label"),
                    o.optString("baseUrl"),
                    o.optString("model")
                )
            }
        } catch (exc: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<ProviderEntry>) {
        val array = JSONArray()
        for (entry in list) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("label", entry.label)
                    .put("baseUrl", entry.baseUrl)
                    .put("model", entry.model)
            )
        }
        prefs.edit().putString("providers", array.toString()).apply()
    }

    /** False when the list is full: 25 is the ceiling, and it says so. */
    fun add(label: String, baseUrl: String, model: String, key: String): Boolean {
        val list = entries()
        if (list.size >= MAX_PROVIDERS) return false
        val entry = ProviderEntry(
            id = UUID.randomUUID().toString().take(8),
            label = label.trim(),
            baseUrl = baseUrl.trim().trimEnd('/'),
            model = model.trim()
        )
        save(list + entry)
        if (key.isNotBlank()) setKey(entry.id, key)
        if (activeId().isEmpty()) setActive(entry.id)
        return true
    }

    fun remove(id: String) {
        val list = entries().filterNot { it.id == id }
        save(list)
        prefs.edit().remove("key_$id").apply()
        if (activeId() == id) setActive(list.firstOrNull()?.id.orEmpty())
    }

    fun setModel(id: String, model: String) {
        save(entries().map { if (it.id == id) it.copy(model = model.trim()) else it })
    }

    fun activeId(): String = prefs.getString("active_provider", "").orEmpty()

    fun setActive(id: String) = prefs.edit().putString("active_provider", id).apply()

    fun active(): ProviderEntry? = entries().firstOrNull { it.id == activeId() }

    fun key(id: String): String = SecretBox.open(prefs.getString("key_$id", "").orEmpty())

    fun setKey(id: String, value: String) {
        prefs.edit().putString("key_$id", SecretBox.seal(value.trim())).apply()
    }

    fun hasKey(id: String): Boolean = key(id).isNotBlank()

    /** The provider's privacy line is said once, before anything leaves the phone. */
    /** Online, offline, or let the app decide. Automatic until the person says otherwise. */
    fun mode(): Mode = try {
        Mode.valueOf(prefs.getString("mode", Mode.AUTOMATIC.name).orEmpty())
    } catch (exc: Exception) {
        Mode.AUTOMATIC
    }

    fun setMode(mode: Mode) {
        prefs.edit().putString("mode", mode.name).apply()
    }

    fun privacySaid(id: String): Boolean = prefs.getBoolean("privacy_$id", false)

    fun markPrivacySaid(id: String) {
        prefs.edit().putBoolean("privacy_$id", true).apply()
    }

    fun callsToday(): Int {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return if (prefs.getString("budget_date", "") == today) prefs.getInt("budget_count", 0) else 0
    }

    fun remaining(): Int = (DAILY_CALLS - callsToday()).coerceAtLeast(0)

    fun recordCall() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        prefs.edit().putString("budget_date", today).putInt("budget_count", callsToday() + 1).apply()
    }

    fun lastCallAt(): Long = prefs.getLong("last_call", 0L)

    fun markCallNow() {
        prefs.edit().putLong("last_call", System.currentTimeMillis()).apply()
    }

    companion object {
        const val MAX_PROVIDERS = 25
        const val DAILY_CALLS = 100
        const val MIN_GAP_MS = 4000L

        private val PRESETS = listOf(
            ProviderEntry("gemini", "Google AI Studio", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash"),
            ProviderEntry("nvidia", "NVIDIA", "https://integrate.api.nvidia.com/v1", "meta/llama-3.3-70b-instruct"),
            ProviderEntry("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
            ProviderEntry("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
            ProviderEntry("groq", "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile")
        )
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
