package dev.saptam.sightsmith

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * One model behind one interface: Google AI Studio (Gemini), NVIDIA's developer API,
 * or any OpenAI-compatible endpoint.
 *
 * Same shape as the desktop build: the provider's own error text is shown rather than a
 * generic failure, a rate limit is retried a couple of times, and each provider carries
 * the one line about where the screen text goes.
 */
class ProviderError(message: String) : Exception(message)

interface Provider {
    val name: String
    val privacy: String
    fun complete(system: String, prompt: String): String
}

object Providers {
    const val GEMINI = "gemini"
    const val NVIDIA = "nvidia"
    const val OPENAI = "openai"
    const val DEFAULT = GEMINI

    val NAMES = listOf(GEMINI, NVIDIA, OPENAI)

    fun label(name: String): String = when (name) {
        GEMINI -> "Google AI Studio"
        NVIDIA -> "NVIDIA"
        else -> "OpenAI-compatible"
    }

    fun defaultModel(name: String): String = when (name) {
        GEMINI -> "gemini-2.5-flash"
        NVIDIA -> "meta/llama-3.3-70b-instruct"
        else -> "gpt-4o-mini"
    }

    fun privacy(name: String): String = when (name) {
        GEMINI -> "Google's terms for unpaid AI Studio quota say what you send may be used to improve its products and read by human reviewers; a billed key does not carry that clause."
        NVIDIA -> "NVIDIA's API terms apply to what you send, and the free developer tier has its own rate limits."
        else -> "Your OpenAI-compatible endpoint's own terms apply. Point it at a server on this phone and nothing leaves the device."
    }

    fun defaultBase(name: String): String = when (name) {
        GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
        NVIDIA -> "https://integrate.api.nvidia.com/v1"
        else -> "https://api.openai.com/v1"
    }

    fun make(name: String, key: String, model: String, baseUrl: String = ""): Provider {
        val chosen = model.ifBlank { defaultModel(name) }
        val base = baseUrl.ifBlank { defaultBase(name) }.trimEnd('/')
        return when (name) {
            GEMINI -> Gemini(key, chosen)
            NVIDIA -> OpenAiCompat(NVIDIA, "https://integrate.api.nvidia.com/v1", key, chosen)
            else -> OpenAiCompat(OPENAI, base, key, chosen)
        }
    }
}

internal class Gemini(private val key: String, private val model: String) : Provider {
    override val name = Providers.GEMINI
    override val privacy = Providers.privacy(Providers.GEMINI)

    override fun complete(system: String, prompt: String): String {
        if (key.isBlank()) throw ProviderError("no key for Google AI Studio")
        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
            .put(
                "generationConfig",
                JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json")
            )
        val reply = Http.post(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            body,
            mapOf("x-goog-api-key" to key),
            name
        )
        val candidates = reply.optJSONArray("candidates")
            ?: throw ProviderError("$name sent no answer back")
        val text = StringBuilder()
        for (i in 0 until candidates.length()) {
            val parts = candidates.optJSONObject(i)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: continue
            for (j in 0 until parts.length()) text.append(parts.getJSONObject(j).optString("text"))
        }
        if (text.isBlank()) throw ProviderError("$name answered with nothing")
        return text.toString()
    }
}

internal class OpenAiCompat(
    override val name: String,
    private val baseUrl: String,
    private val key: String,
    private val model: String
) : Provider {
    override val privacy = Providers.privacy(name)

    override fun complete(system: String, prompt: String): String {
        if (key.isBlank()) throw ProviderError("no key for ${Providers.label(name)}")
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", prompt))
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put("messages", messages)
        val reply = Http.post(
            "$baseUrl/chat/completions",
            body,
            mapOf("authorization" to "Bearer $key"),
            name
        )
        val choices = reply.optJSONArray("choices")
            ?: throw ProviderError("$name sent no choices back")
        val content = choices.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
            .orEmpty()
        if (content.isBlank()) throw ProviderError("$name answered with nothing")
        return content
    }
}

internal object Http {

    fun post(
        url: String,
        body: JSONObject,
        headers: Map<String, String>,
        provider: String,
        attempts: Int = 3
    ): JSONObject {
        var last = "$provider failed"
        for (attempt in 1..attempts) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 60000
                    doOutput = true
                    setRequestProperty("content-type", "application/json")
                    for ((key, value) in headers) setRequestProperty(key, value)
                }
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code in 200..299) return JSONObject(text)
                last = explain(code, text, provider)
                if ((code == 429 || code >= 500) && attempt < attempts) {
                    Thread.sleep(retryAfter(text) ?: (2000L * attempt))
                    continue
                }
                throw ProviderError(last)
            } catch (exc: ProviderError) {
                throw exc
            } catch (exc: Exception) {
                last = "$provider is unreachable: ${exc.message ?: exc.javaClass.simpleName}"
                if (attempt < attempts) {
                    Thread.sleep(2000L * attempt)
                    continue
                }
                throw ProviderError(last)
            } finally {
                connection?.disconnect()
            }
        }
        throw ProviderError(last)
    }

    private fun explain(code: Int, text: String, provider: String): String {
        var message = text.take(300)
        try {
            val inner = JSONObject(text).opt("error")
            if (inner is JSONObject) message = inner.optString("message", message)
        } catch (_: Exception) {
            // Not JSON: the provider's plain text is the message.
        }
        return "HTTP $code from $provider: $message"
    }

    private fun retryAfter(text: String): Long? {
        val match = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)s\"").find(text) ?: return null
        return match.groupValues[1].toLongOrNull()?.times(1000)
    }
}
