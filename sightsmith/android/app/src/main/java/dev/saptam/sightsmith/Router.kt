package dev.saptam.sightsmith

/**
 * Which model answers.
 *
 * Three settings, and the same rule underneath all of them: say who answered. The marker
 * is not decoration - a person looking at a slow answer deserves to know it came from a
 * small model on the phone rather than a big one over the network.
 */
enum class Mode { ONLINE, OFFLINE, AUTOMATIC }

/** What the router decided, in words a person can read. */
class Choice(
    val mode: Mode,
    val offline: Boolean,
    val label: String,
    val reason: String
) {
    /** The one line that goes under an answer. */
    fun marker(): String = if (offline) {
        "Answered by $label, on this phone."
    } else {
        "Answered by $label, over the network."
    }
}

object Router {

    /**
     * [offlineUsable] is the measured benchmark verdict, not the spec sheet: a model the
     * phone cannot run at a usable speed should not be picked just because it is present.
     */
    fun choose(
        mode: Mode,
        onlineLabel: String?,
        offlineLabel: String?,
        reachable: Boolean,
        offlineUsable: Boolean
    ): Choice? {
        val online = onlineLabel?.takeIf { it.isNotBlank() }
        val offline = offlineLabel?.takeIf { it.isNotBlank() }

        fun onNetwork(): Choice? = online?.let {
            Choice(Mode.ONLINE, false, it, if (reachable) "chosen" else "network looks down")
        }

        fun onPhone(): Choice? = offline?.let {
            Choice(Mode.OFFLINE, true, it, if (offlineUsable) "chosen" else "slow, but it is here")
        }

        return when (mode) {
            Mode.ONLINE -> onNetwork() ?: onPhone()
            Mode.OFFLINE -> onPhone() ?: onNetwork()
            Mode.AUTOMATIC -> when {
                offline != null && offlineUsable -> onPhone()
                online != null && reachable -> onNetwork()
                offline != null -> onPhone()
                else -> onNetwork()
            }
        }
    }

    /** What to say when nothing can answer, instead of a spinner that never stops. */
    fun nothingToSayIt(mode: Mode): String = when (mode) {
        Mode.OFFLINE -> "No model is on this phone yet. Download one, or switch to online."
        Mode.ONLINE -> "No provider with a key is set up. Add one, or switch to offline."
        Mode.AUTOMATIC -> "Nothing can answer yet: no model on the phone and no provider with a key."
    }
}

/** The phone's own model, behind the same interface the network providers use. */
class LocalProvider(
    private val engine: LocalEngine,
    override val name: String
) : Provider {

    override val privacy =
        "This answer comes from a model on the phone. What you say to it does not leave the device."

    override fun complete(system: String, prompt: String): String {
        val answer = engine.generate("$system\n\n$prompt", 256)
        if (answer.isBlank()) throw ProviderError("The model on this phone gave nothing back.")
        return answer
    }
}
