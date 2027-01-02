package dev.saptam.sightsmith

/**
 * The action vocabulary, the local grammar and the validation rules.
 *
 * This mirrors sightsmith.py on the desktop: the same action names, the same local
 * grammar that needs no model and no key, and the same rule that a bad action is
 * refused before it touches the screen. Nothing here imports an Android class, so
 * these rules run under a plain JVM test as well as on the phone.
 */
object Actions {
    const val CLICK = "click"
    const val TYPE = "type"
    const val KEY = "key"
    const val SCROLL = "scroll"
    const val OPEN = "open"
    const val WAIT = "wait"
    const val DONE = "done"
    const val STOP = "stop"
    const val BACK = "back"
    const val HOME = "home"
    const val RECENTS = "recents"
    const val SCREENSHOT = "screenshot"
    const val INTENT = "intent"
    const val LOCK = "lock"

    /** The only two intents Sightsmith sends: an alarm and a timer. Nothing else. */
    const val SET_ALARM = "android.intent.action.SET_ALARM"
    const val SET_TIMER = "android.intent.action.SET_TIMER"
    val INTENTS = setOf(SET_ALARM, SET_TIMER)

    val ALL = listOf(
        CLICK, TYPE, KEY, SCROLL, OPEN, WAIT, DONE, STOP, BACK, HOME, RECENTS, SCREENSHOT, INTENT,
        LOCK
    )

    /** Actions that run with no key, no network and no model. */
    val LOCAL = setOf(CLICK, TYPE, KEY, SCROLL, OPEN, WAIT, STOP, BACK, HOME, RECENTS, INTENT, LOCK)

    /** Actions that make no claim about what changed on screen. */
    val NO_CLAIM = setOf(WAIT, STOP, DONE, SCREENSHOT, LOCK)

    /** Keys Android will let an accessibility service press without root. */
    val KEYS = setOf("back", "home", "recents")

    const val MAX_TEXT = 4000
    const val MAX_WAIT = 30.0
    const val MAX_SCROLLS = 20

    fun isLocal(type: String): Boolean = type in LOCAL
}

data class Target(
    val kind: String = "element",
    val name: String = "",
    val title: String = "",
    val x: Int = 0,
    val y: Int = 0
)

data class Action(
    val type: String,
    val target: Target? = null,
    val text: String = "",
    val combo: String = "",
    val dy: Int = 0,
    val dx: Int = 0,
    val seconds: Double = 0.0,
    val summary: String = ""
) {
    /** Stable identity for the repeat guard: the same action again is a loop. */
    fun signature(): String = listOf(
        type,
        target?.kind.orEmpty(),
        target?.name.orEmpty(),
        target?.title.orEmpty(),
        (target?.x ?: 0).toString(),
        (target?.y ?: 0).toString(),
        text,
        combo,
        dy.toString(),
        dx.toString(),
        seconds.toString()
    ).joinToString("|")

    /** One short phrase for the status line and for the voice in a later stage. */
    fun describe(): String = when (type) {
        Actions.CLICK -> "tap ${target?.name.orEmpty()}"
        Actions.TYPE -> "type \"${text.take(40)}\""
        Actions.KEY -> "press $combo"
        Actions.SCROLL -> if (dy >= 0) "scroll down" else "scroll up"
        Actions.OPEN -> "open ${target?.name.orEmpty()}"
        Actions.WAIT -> "wait ${seconds}s"
        Actions.BACK -> "go back"
        Actions.HOME -> "go home"
        Actions.RECENTS -> "open recents"
        Actions.INTENT -> summary.ifBlank { "use ${target?.title.orEmpty()}" }
        Actions.LOCK -> "lock the screen"
        else -> type
    }
}

object Rules {
    private val COMBO = Regex("^[A-Za-z0-9+_\\- ]{1,40}$")
    private val TARGET_KINDS = setOf("element", "window", "point")

    /** Null when the action is fine, otherwise the reason it is refused. */
    fun check(action: Action, screenWidth: Int = -1, screenHeight: Int = -1): String? {
        if (action.type !in Actions.ALL) return "unknown action \"${action.type}\""
        when (action.type) {
            Actions.INTENT -> {
                if (action.combo !in Actions.INTENTS) return "that is not an intent Sightsmith sends"
                if (action.text.length > 200) return "the intent details are too long"
            }
            Actions.CLICK -> {
                val target = action.target ?: return "a click needs a target"
                if (target.kind !in TARGET_KINDS) return "a target must be an element, a window or a point"
                if (target.kind == "element" && target.name.isBlank()) return "an element target needs a name"
                if (target.kind == "window" && target.title.isBlank()) return "a window target needs a title"
                if (target.kind == "point") {
                    if (target.x < 0 || target.y < 0) return "point coordinates must not be negative"
                    if (screenWidth > 0 && screenHeight > 0 &&
                        (target.x > screenWidth || target.y > screenHeight)
                    ) {
                        return "point ${target.x},${target.y} is outside the ${screenWidth}x${screenHeight} screen"
                    }
                }
            }
            Actions.TYPE -> {
                if (action.text.isEmpty()) return "nothing to type"
                if (action.text.length > Actions.MAX_TEXT) {
                    return "${action.text.length} characters is longer than the ${Actions.MAX_TEXT} a single step allows"
                }
                if (action.text.any { it.code < 9 }) return "the text contains control characters"
            }
            Actions.KEY -> {
                if (!COMBO.matches(action.combo)) return "a key step needs a key name like back"
                if (action.combo.lowercase() !in Actions.KEYS) {
                    return "Android cannot press \"${action.combo}\" without root; tap the control instead"
                }
            }
            Actions.WAIT -> {
                if (action.seconds < 0 || action.seconds > Actions.MAX_WAIT) {
                    return "a wait must be between 0 and ${Actions.MAX_WAIT.toInt()} seconds"
                }
            }
            Actions.OPEN -> {
                if (action.target?.name.orEmpty().isBlank()) return "an open step needs an app name"
            }
            Actions.DONE -> {
                if (action.summary.isBlank()) return "a done step needs a summary"
            }
        }
        return null
    }
}

/**
 * What people actually say all day, understood with no model.
 *
 * Anything that does not match here needs a model, and the app says so instead of
 * guessing.
 */
object LocalGrammar {
    private val SCROLL = Regex("^(scroll\\s+)?(down|up)(\\s+(\\d+))?$", RegexOption.IGNORE_CASE)
    private val KEY = Regex("^press\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val TYPE = Regex("^type\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val CLICK = Regex("^(?:click|tap)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val OPEN = Regex("^open\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val WAIT = Regex("^wait\\s+(\\d+(?:\\.\\d+)?)$", RegexOption.IGNORE_CASE)
    private val STOP = Regex("^stop$", RegexOption.IGNORE_CASE)
    private val GLOBAL = Regex("^(back|home|recents)$", RegexOption.IGNORE_CASE)

    /** The action this text asks for, or null when only a model can read it. */
    fun parse(input: String): Action? {
        val text = input.trim()
        if (text.isEmpty()) return null

        SCROLL.matchEntire(text)?.let { match ->
            val steps = (match.groupValues[4].toIntOrNull() ?: 1).coerceIn(1, Actions.MAX_SCROLLS)
            val down = match.groupValues[2].equals("down", ignoreCase = true)
            return Action(Actions.SCROLL, dy = if (down) steps else -steps)
        }
        STOP.matchEntire(text)?.let { return Action(Actions.STOP) }
        GLOBAL.matchEntire(text)?.let { match ->
            return Action(Actions.KEY, combo = match.groupValues[1].lowercase())
        }
        WAIT.matchEntire(text)?.let { match ->
            return Action(Actions.WAIT, seconds = match.groupValues[1].toDouble())
        }
        OPEN.matchEntire(text)?.let { match ->
            return Action(Actions.OPEN, target = Target(kind = "app", name = match.groupValues[1].trim()))
        }
        KEY.matchEntire(text)?.let { match ->
            return Action(Actions.KEY, combo = match.groupValues[1].trim().lowercase())
        }
        CLICK.matchEntire(text)?.let { match ->
            return Action(Actions.CLICK, target = Target(kind = "element", name = match.groupValues[1].trim()))
        }
        TYPE.matchEntire(text)?.let { match ->
            return Action(Actions.TYPE, text = match.groupValues[1])
        }
        return null
    }
}
