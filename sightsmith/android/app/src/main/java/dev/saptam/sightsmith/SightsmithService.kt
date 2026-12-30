package dev.saptam.sightsmith

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * The service that can see the screen.
 *
 * It does nothing on its own. It holds the connection, hands out a snapshot while a
 * command is running, and lets the runner act on live nodes. No listening, no
 * background collection, no network in here.
 */
class SightsmithService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        attach(this)
    }

    override fun onDestroy() {
        detach(this)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Nothing is collected in the background. The screen is read only while a
        // command is running, and the runner asks for it.
    }

    override fun onInterrupt() {}

    /** What is on screen right now, as named elements. */
    fun snapshot(): Snapshot {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        val title = if (root == null) "" else NodeReader.labelOf(root)
        return NodeReader.read(root, pkg, title)
    }

    /** The live tree, so the runner can resolve a label at the moment it acts. */
    fun tree(): AccessibilityNodeInfo? = rootInActiveWindow

    fun screenSize(): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        return Pair(metrics.widthPixels, metrics.heightPixels)
    }

    companion object {
        @Volatile
        private var current: SightsmithService? = null

        fun instance(): SightsmithService? = current

        fun isRunning(): Boolean = current != null

        private fun attach(service: SightsmithService) {
            current = service
        }

        private fun detach(service: SightsmithService) {
            if (current === service) current = null
        }
    }
}
