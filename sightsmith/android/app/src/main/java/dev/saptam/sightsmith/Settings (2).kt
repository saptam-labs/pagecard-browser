package dev.saptam.sightsmith

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

    var key: String
        get() = prefs.getString("key_$provider", "") ?: ""
        set(value) {
            prefs.edit().putString("key_$provider", value).apply()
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
