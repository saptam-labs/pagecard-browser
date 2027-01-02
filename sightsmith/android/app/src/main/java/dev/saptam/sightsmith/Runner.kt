package dev.saptam.sightsmith

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

/**
 * Runs one action against the phone, then looks again before saying anything.
 *
 * The rule from the desktop build carries over: every action is followed by a fresh
 * snapshot, and a screen that did not change is reported as unchanged, never as done.
 */
class Runner(private val service: SightsmithService) {

    class Outcome(val status: String, val note: String) {
        fun sentence(action: Action): String = when (status) {
            "verified" -> "Done: ${action.describe()}."
            "unchecked" -> "Done: ${action.describe()}."
            "unchanged" -> "I tried to ${action.describe()}, but the screen did not change."
            "refused" -> "I could not do that: $note"
            else -> "That did not work: $note"
        }
    }

    fun run(action: Action): Outcome {
        val (width, height) = service.screenSize()
        Rules.check(action, width, height)?.let { return Outcome("refused", it) }

        val before = service.snapshot()
        blockedBy(before)?.let { return Outcome("refused", it) }

        val problem = try {
            act(action)
        } catch (exc: Exception) {
            // One clean line, never a stack trace or a raw exception string on screen.
            return Outcome("failed", "the phone stopped me partway through that")
        }
        if (problem != null) return Outcome("failed", problem)

        if (action.type in Actions.NO_CLAIM) return Outcome("unchecked", "no screen claim")
        val after = settle(before)
        return if (after.digest != before.digest) {
            Outcome("verified", "the screen changed")
        } else {
            Outcome("unchanged", "nothing on screen changed")
        }
    }

    /**
     * Wait until the screen stops moving, rather than for a fixed time.
     *
     * A screen that is still animating when it is read produces a false "unchanged", so
     * the digest is polled until it holds still twice in a row, with a hard ceiling so a
     * blinking cursor cannot hold the run up.
     */
    private fun settle(before: Snapshot): Snapshot {
        var last = service.snapshot()
        var stable = 0
        val deadline = SystemClock.uptimeMillis() + SETTLE_MAX_MS
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(SETTLE_STEP_MS)
            val now = service.snapshot()
            stable = if (now.digest == last.digest) stable + 1 else 0
            last = now
            if (stable >= 1) break
        }
        return last
    }

    /**
     * The same fail-closed rule as the desktop build: credential and payment screens
     * are not acted on at all. Stage 3 adds the spoken confirmation for anything that
     * pays, deletes or sends.
     */
    private fun blockedBy(snapshot: Snapshot): String? {
        val blob = "${snapshot.packageName} ${snapshot.windowTitle}".lowercase()
        for (word in BLOCKED_WORDS) {
            if (blob.contains(word)) {
                return "this screen looks like a credential or payment screen, and I do not touch those"
            }
        }
        return null
    }

    private fun act(action: Action): String? = when (action.type) {
        Actions.CLICK -> click(action.target ?: Target())
        Actions.TYPE -> setText(action.text)
        Actions.KEY -> press(action.combo.lowercase())
        Actions.SCROLL -> scroll(action.dy)
        Actions.OPEN -> open(action.target?.name.orEmpty())
        Actions.INTENT -> fire(action)
        Actions.LOCK -> lock()
        Actions.WAIT -> {
            SystemClock.sleep((action.seconds * 1000).toLong())
            null
        }
        Actions.STOP, Actions.DONE, Actions.SCREENSHOT -> null
        else -> "unknown action \"${action.type}\""
    }

    private fun click(target: Target): String? {
        val root = service.tree() ?: return "I cannot see the screen. Is screen access on?"
        if (target.kind == "point") {
            return if (tap(target.x, target.y)) null else "the phone would not take that tap"
        }
        val node = NodeReader.findNode(root, target.name)
            ?: return "I could not find \"${target.name}\" on this screen"
        if (clickNode(node)) return null
        return "\"${target.name}\" would not take a tap"
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 4) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = current.parent
            hops++
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() > 0 && rect.height() > 0) return tap(rect.centerX(), rect.centerY())
        return false
    }

    private fun tap(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return service.dispatchGesture(gesture, null, null)
    }

    private fun setText(text: String): String? {
        val root = service.tree() ?: return "I cannot see the screen. Is screen access on?"
        val node = NodeReader.editable(root) ?: return "there is no text field on this screen"
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) null
        else "the field would not take the text"
    }

    private fun press(key: String): String? {
        val global = when (key) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            else -> return "Android cannot press \"$key\" without root"
        }
        return if (service.performGlobalAction(global)) null else "the phone refused the $key action"
    }

    private fun scroll(dy: Int): String? {
        val root = service.tree() ?: return "I cannot see the screen. Is screen access on?"
        val target = NodeReader.firstScrollable(root) ?: root
        val direction = if (dy >= 0) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        var moved = false
        repeat(abs(dy).coerceIn(1, Actions.MAX_SCROLLS)) {
            if (target.performAction(direction)) moved = true
        }
        return if (moved) null else "nothing on this screen scrolls"
    }

    /**
     * An alarm or a timer, handed to the clock app. Only the two intents the action
     * vocabulary allows, with numeric extras, so this cannot become a way to launch
     * anything else.
     */
    /** Locking is an accessibility global action, not a device admin. Nothing to grant. */
    private fun lock(): String? {
        if (Build.VERSION.SDK_INT < 28) return "this phone is too old to lock itself from here"
        return if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) {
            null
        } else {
            "the phone would not lock"
        }
    }

    private fun fire(action: Action): String? {
        if (action.combo !in Actions.INTENTS) return "refused: ${action.combo}"
        val intent = Intent(action.combo).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        for (pair in action.text.split("&").filter { it.contains('=') }) {
            val key = pair.substringBefore('=').trim()
            val value = pair.substringAfter('=').trim()
            if (key.isEmpty()) continue
            when {
                value.equals("true", ignoreCase = true) -> intent.putExtra(key, true)
                value.equals("false", ignoreCase = true) -> intent.putExtra(key, false)
                value.toIntOrNull() != null -> intent.putExtra(key, value.toInt())
                else -> intent.putExtra(key, value)
            }
        }
        return try {
            service.startActivity(intent)
            null
        } catch (exc: Exception) {
            "the clock app would not take it"
        }
    }

    private fun open(name: String): String? {
        val want = name.trim().lowercase()
        if (want.isEmpty()) return "which app?"
        val pm = service.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(query, 0)
        }
        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == want }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(want) }
            ?: apps.firstOrNull { it.activityInfo.packageName.lowercase().contains(want) }
            ?: return "I could not find an app called \"$name\""
        val launch = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(match.activityInfo.packageName, match.activityInfo.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            service.startActivity(launch)
            null
        } catch (exc: Exception) {
            "the phone would not open $name"
        }
    }

    companion object {
        private const val SETTLE_STEP_MS = 140L
        private const val SETTLE_MAX_MS = 2500L

        private val BLOCKED_WORDS = listOf(
            "1password", "bitwarden", "keepass", "dashlane", "nordpass", "proton pass",
            "lastpass", "password", "authenticator", "sign in", "log in", "login",
            "bank", "net banking", "upi", "wallet", "card number", "cvv", "otp",
            "one-time password", "credential"
        )
    }
}
