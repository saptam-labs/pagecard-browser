package dev.saptam.sightsmith

import org.json.JSONObject

/**
 * The model answers with one JSON object: what it is about to do, what it expects, and
 * one short sentence for the person. Anything else is refused rather than guessed at.
 */
class Reply(val say: String, val action: Action, val expect: String)

object Replies {

    fun parse(text: String): Reply {
        var body = text.trim()
        if (body.startsWith("```")) {
            body = body.replace(Regex("^```[a-zA-Z]*\\n"), "").replace(Regex("\\n```$"), "")
        }
        val start = body.indexOf('{')
        val end = body.lastIndexOf('}')
        if (start < 0 || end <= start) {
            throw ProviderError("the model did not answer with JSON: ${body.take(200)}")
        }
        val json = try {
            JSONObject(body.substring(start, end + 1))
        } catch (exc: Exception) {
            throw ProviderError("the model's JSON did not parse: ${exc.message}")
        }
        if (!json.has("action")) throw ProviderError("the model's JSON had no action")
        val raw = json.optJSONObject("action")
            ?: throw ProviderError("the model's action was not an object")
        return Reply(json.optString("say"), toAction(raw), json.optString("expect"))
    }

    fun toAction(raw: JSONObject): Action {
        val type = raw.optString("type")
        val target = raw.optJSONObject("target")
        return Action(
            type = type,
            target = target?.let {
                Target(
                    kind = it.optString("kind", "element"),
                    name = it.optString("name"),
                    title = it.optString("title"),
                    x = it.optInt("x", 0),
                    y = it.optInt("y", 0)
                )
            },
            text = raw.optString("text"),
            combo = raw.optString("combo"),
            dy = raw.optInt("dy", 0),
            dx = raw.optInt("dx", 0),
            seconds = raw.optDouble("seconds", 0.0),
            summary = raw.optString("summary")
        )
    }
}
