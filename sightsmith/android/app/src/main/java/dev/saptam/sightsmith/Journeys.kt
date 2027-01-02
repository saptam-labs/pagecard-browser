package dev.saptam.sightsmith

/**
 * Named journeys: the few things a person says out loud, turned into one exact action
 * with no model and no key.
 *
 * Each journey either understands the whole request or returns null. A half-understood
 * "set an alarm for half seven" is not turned into a wrong alarm; it goes to the model
 * instead, or gets a plain refusal. Nothing here imports an Android class, so the
 * reading of "7:30" and "10 minutes" is testable on a plain JVM.
 */
object Journeys {

    /** A time of day, in the phone's own 24-hour terms. */
    data class Clock(val hour: Int, val minute: Int) {
        val label: String get() = "%02d:%02d".format(hour, minute)
    }

    private val ALARM = Regex(
        "^(?:set an alarm|set alarm|wake me)(?:\\s+(?:for|at))?\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val LOCK = Regex(
        "^(?:lock(?:\\s+(?:the|my))?\\s+(?:screen|phone)|turn off the screen|screen off)$",
        RegexOption.IGNORE_CASE
    )
    private val TIMER = Regex(
        "^(?:set a timer|timer)(?:\\s+for)?\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    /** The steps this request needs, or null when it is not a journey we know. */
    fun expand(input: String): List<Action>? {
        val text = input.trim()
        if (LOCK.matchEntire(text) != null) {
            return listOf(Action(Actions.LOCK, summary = "lock the screen"))
        }
        ALARM.matchEntire(text)?.let { match ->
            val clock = clockTime(match.groupValues[1]) ?: return null
            return listOf(
                Action(
                    Actions.INTENT,
                    target = Target(kind = "intent", title = "the clock app"),
                    combo = Actions.SET_ALARM,
                    text = "hour=${clock.hour}&minutes=${clock.minute}&skip_ui=true",
                    summary = "set an alarm for ${clock.label}"
                )
            )
        }
        TIMER.matchEntire(text)?.let { match ->
            val seconds = duration(match.groupValues[1]) ?: return null
            val minutes = seconds / 60
            val said = if (minutes >= 1) "$minutes minutes" else "$seconds seconds"
            return listOf(
                Action(
                    Actions.INTENT,
                    target = Target(kind = "intent", title = "the clock app"),
                    combo = Actions.SET_TIMER,
                    text = "length=$seconds&skip_ui=true",
                    summary = "set a timer for $said"
                )
            )
        }
        return null
    }

    /**
     * Reads the ways people give a time: "7:30", "7.30", "7 30", "6 45 am", "19:05".
     * The answer is in 24 hours. Null when the words are not a time at all.
     */
    fun clockTime(raw: String): Clock? {
        val cleaned = raw.lowercase().trim().replace(".", ":").replace(" ", ":")
            .replace("::", ":")
        val twelve = cleaned.contains("am") || cleaned.contains("pm")
        val pm = cleaned.contains("pm")
        val digits = cleaned.replace("am", "").replace("pm", "").trim().trimEnd(':')
        val parts = digits.split(":").filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = if (parts.size == 2) (parts[1].toIntOrNull() ?: return null) else 0
        if (minute !in 0..59) return null
        var settled = hour
        if (twelve) {
            if (hour !in 1..12) return null
            settled = if (pm) (if (hour == 12) 12 else hour + 12) else (if (hour == 12) 0 else hour)
        }
        if (settled !in 0..23) return null
        return Clock(settled, minute)
    }

    /** "10 minutes", "90 seconds", "1 hour", "half an hour" -> seconds. Null when unclear. */
    fun duration(raw: String): Int? {
        val text = raw.lowercase().trim()
        if (text.startsWith("half an hour") || text.startsWith("half hour")) return 1800
        val match = Regex("^(\\d{1,4})\\s*(second|seconds|sec|minute|minutes|min|hour|hours|hr|hrs)$")
            .matchEntire(text) ?: return null
        val amount = match.groupValues[1].toIntOrNull() ?: return null
        val seconds = when (match.groupValues[2]) {
            "second", "seconds", "sec" -> amount
            "minute", "minutes", "min" -> amount * 60
            else -> amount * 3600
        }
        return seconds.takeIf { it in 1..(24 * 3600) }
    }
}
