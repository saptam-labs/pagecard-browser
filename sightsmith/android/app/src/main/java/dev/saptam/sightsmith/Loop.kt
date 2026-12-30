package dev.saptam.sightsmith

/**
 * The loop: look at the screen, ask the model for one step, check it, do it, look
 * again, and say what actually happened.
 *
 * The rules carried over from the desktop build: nothing is half-executed, a bad step
 * is refused with the reason, the same step three times in a row ends the run, and a
 * screen that did not change is never reported as done.
 */
class Loop(
    private val service: SightsmithService,
    private val provider: Provider,
    private val settings: Settings,
    private val privacySaid: () -> Boolean,
    private val markPrivacySaid: () -> Unit,
    private val confirm: (String) -> Boolean,
    private val say: (String) -> Unit
) {
    class Result(val ok: Boolean, val message: String, val steps: List<String>)

    fun run(task: String, maxSteps: Int = DEFAULT_STEPS): Result {
        val steps = ArrayList<String>()
        if (settings.remaining() <= 0) {
            return Result(false, "I have done as much as I should today. Try again tomorrow.", steps)
        }
        if (!privacySaid()) {
            say(provider.privacy)
            markPrivacySaid()
        }

        val runner = Runner(service)
        val history = ArrayList<String>()
        val repeats = HashMap<String, Int>()
        var unchanged = 0
        var width = 0
        var height = 0

        for (index in 1..maxSteps) {
            val screen = service.snapshot()
            if (screen.packageName.isEmpty()) {
                return Result(false, "I cannot see the screen. Is screen access still on?", steps)
            }
            Safety.screenBlocked(screen.packageName, screen.windowTitle)?.let { why ->
                return Result(false, "I stopped: $why", steps)
            }
            if (width == 0) {
                val size = service.screenSize()
                width = size.first
                height = size.second
            }

            val gap = System.currentTimeMillis() - settings.lastCallAt()
            if (gap in 1 until Settings.MIN_GAP_MS) Thread.sleep(Settings.MIN_GAP_MS - gap)

            val reply = try {
                val text = provider.complete(systemPrompt(), prompt(task, screen, history))
                settings.recordCall()
                settings.markCallNow()
                Replies.parse(text)
            } catch (exc: ProviderError) {
                return Result(false, "The model step failed: ${exc.message}", steps)
            }

            if (reply.say.isNotBlank()) say(reply.say)
            val action = reply.action
            val problem = Rules.check(action, width, height)
            if (problem != null) {
                steps.add("$index: ${action.type} refused - $problem")
                history.add("step $index was refused: $problem")
                continue
            }
            if (action.type == Actions.DONE) {
                steps.add("$index: done - ${action.summary}")
                return Result(true, action.summary.ifBlank { "Done." }, steps)
            }

            val signature = action.signature()
            val seen = (repeats[signature] ?: 0) + 1
            repeats[signature] = seen
            if (seen > 3) {
                return Result(false, "The same step ran three times without progress, so I stopped.", steps)
            }

            val decision = Safety.check(action, screen.packageName, screen.windowTitle)
            if (!decision.allowed) return Result(false, "I stopped: ${decision.reason}", steps)
            if (decision.needsConfirm) {
                val yes = confirm("About to: ${action.describe()}. ${decision.reason}. Continue?")
                if (!yes) return Result(false, "I did not do it: no yes given.", steps)
            }

            val outcome = runner.run(action)
            steps.add("$index: ${action.describe()} - ${outcome.status} (${outcome.note})")
            history.add("step $index ${action.describe()} -> ${outcome.status}. expected: ${reply.expect}")
            say(outcome.sentence(action))
            unchanged = if (outcome.status == "unchanged") unchanged + 1 else 0
            if (unchanged >= 3) {
                return Result(false, "Three steps in a row changed nothing, so I stopped.", steps)
            }
        }
        return Result(false, "I stopped after $maxSteps steps without finishing.", steps)
    }

    /**
     * What leaves the phone, and nothing else: the command, a digest of the screen, the
     * labels and positions of the controls on it, and the steps already taken. No app
     * name, no window title, no screenshot, no text that was typed into a field.
     */
    private fun prompt(task: String, screen: Snapshot, history: List<String>): String = buildString {
        appendLine("The user asked: $task")
        appendLine("Page digest: ${screen.digest}")
        appendLine()
        appendLine("Steps already taken:")
        if (history.isEmpty()) appendLine("(none)") else history.forEach { appendLine(it) }
        appendLine()
        appendLine("The screen belongs to the app ${screen.packageName}.")
        appendLine("Controls on the current screen, one per line, as label|class|left,top,right,bottom:")
        val lines = screen.digestLines(60)
        if (lines.isEmpty()) {
            appendLine("(no named controls: this screen cannot be read)")
        } else {
            lines.forEach { appendLine(it) }
        }
    }

    /**
     * The rules come from assets/system-prompt.txt so they can be edited without
     * touching code. If the file is missing or unreadable, the built-in text is used.
     */
    private fun systemPrompt(): String = try {
        service.assets.open("system-prompt.txt").bufferedReader().use { it.readText() }.trim()
            .ifBlank { SYSTEM }
    } catch (exc: Exception) {
        SYSTEM
    }

    companion object {
        const val DEFAULT_STEPS = 8

        val SYSTEM = """
            You control an Android phone, one step at a time.

            Answer with one JSON object and nothing else:
            {"say": "<one short sentence for the user>",
             "action": <action>,
             "expect": "<what should be different on screen after the action>"}

            Actions:
            {"type":"click","target":{"kind":"element","name":"<visible label>"}}
            {"type":"type","text":"<text>"}
            {"type":"key","combo":"back"}   // back, home or recents only
            {"type":"scroll","dy":1}        // positive scrolls down, negative up
            {"type":"open","target":{"kind":"app","name":"<app name>"}}
            {"type":"wait","seconds":1.5}
            {"type":"done","summary":"<what was achieved, or what could not be>"}

            Rules:
            - Use the exact label shown on screen. Never invent one.
            - One action per reply. Do not describe several steps at once.
            - If the screen does not show what you expected, say so in "say" and pick a
              step that recovers instead of repeating the same action.
            - Banking, password and payment screens are not yours to touch; if one appears,
              stop with done and say why.
            - Stop with done as soon as the request is met, and say plainly if it is not.
        """.trimIndent()
    }
}
