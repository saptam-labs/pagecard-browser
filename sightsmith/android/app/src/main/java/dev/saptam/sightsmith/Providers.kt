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

    /** The one line about where the screen text goes, per protocol rather than per brand. */
    fun privacy(entry: ProviderEntry): String = if (entry.isGemini) {
        "This provider is reached with Google's API terms: what you send may be used to improve its products and read by human reviewers unless you are on a billed key."
    } else {
        "This is the endpoint you added, and its own terms apply to what you send. Point it at a server on this phone and nothing leaves the device."
    }

    fun make(entry: ProviderEntry, key: String): Provider = if (entry.isGemini) {
        Gemini(entry.label, key, entry.model.ifBlank { "gemini-2.5-flash" })
    } else {
        OpenAiCompat(entry.label, entry.baseUrl, key, entry.model)
    }
}

internal class Gemini(
    override val name: String,
    private val key: String,
    private val model: String
) : Provider {
    override val privacy = "This provider is reached with Google's API terms: what you send may be used to improve its products and read by human reviewers unless you are on a billed key."

    override fun complete(system: String, prompt: String): String {
        if (key.isBlank()) throw ProviderError("no key saved for $name")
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
    override val privacy =
        "This is the endpoint you added, and its own terms apply to what you send. Point it at a server on this phone and nothing leaves the device."

    override fun complete(system: String, prompt: String): String {
        if (key.isBlank()) throw ProviderError("no key saved for $name")
        if (model.isBlank()) throw ProviderError("no model set for $name")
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
                    connectTimeout = 15000
                    readTimeout = 30000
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
                last = stageMessage(exc, url, provider)
                if (attempt < minOf(attempts, 2)) {
                    Thread.sleep(400L)
                    continue
                }
                throw ProviderError(last)
            } finally {
                connection?.disconnect()
            }
        }
        throw ProviderError(last)
    }

    /** Name the stage that failed: resolution, connect, TLS, or waiting for the reply. */
    private fun stageMessage(exc: Exception, url: String, provider: String): String {
        val host = try { java.net.URI(url).host ?: url } catch (_: Exception) { url }
        return when (exc) {
            is java.net.UnknownHostException -> "Could not resolve the host in $host. Check the address and the connection."
            is java.net.ConnectException -> "The connection to $host was refused: nothing is listening there."
            is javax.net.ssl.SSLException -> "The secure connection to $host failed (${exc.message ?: "TLS error"})."
            is java.net.SocketTimeoutException -> "$host accepted the connection and then did not reply within 30 seconds, twice."
            else -> "The request to $host failed: ${exc.message ?: exc.javaClass.simpleName}"
        }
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
