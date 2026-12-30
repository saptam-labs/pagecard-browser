package dev.saptam.sightsmith

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * The screen as a list of named elements, not a picture.
 *
 * This is why the element-identity design from the desktop build carries over: a
 * node has a label, a view id, a class and bounds, and the label is resolved against
 * the live tree at the moment of the action, so a stale coordinate cannot be clicked.
 */
data class Element(
    val label: String,
    val viewId: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val bounds: Rect
) {
    fun signature(): String =
        "$label|$viewId|$className|${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
}

class Snapshot(
    val packageName: String,
    val windowTitle: String,
    val elements: List<Element>
) {
    val digest: String = NodeDigest.digest(elements.map { it.signature() })

    /** Exact label first, then a label that contains the words; clickable wins ties. */
    fun find(name: String): Element? {
        val want = name.trim().lowercase()
        if (want.isEmpty()) return null
        val exact = elements.filter { it.label.lowercase() == want }
        if (exact.isNotEmpty()) return exact.firstOrNull { it.clickable } ?: exact.first()
        val loose = elements.filter { it.label.lowercase().contains(want) }
        if (loose.isEmpty()) return null
        return loose.firstOrNull { it.clickable } ?: loose.minByOrNull { it.label.length }
    }

    fun firstEditable(): Element? = elements.firstOrNull { it.editable }

    /**
     * One line per element, as it goes to the model: the label a person would read, the
     * kind of control, and where it is. View ids stay on the phone.
     */
    fun digestLines(limit: Int = 80): List<String> =
        elements.filter { it.label.isNotEmpty() }.take(limit).map { element ->
            val kind = when {
                element.editable -> "field"
                element.clickable -> "button"
                element.scrollable -> "list"
                else -> "text"
            }
            "${element.label}|$kind|${element.bounds.left},${element.bounds.top},${element.bounds.right},${element.bounds.bottom}"
        }
}

object NodeReader {
    const val MAX_NODES = 400
    const val MAX_DEPTH = 30

    fun read(root: AccessibilityNodeInfo?, packageName: String, windowTitle: String): Snapshot {
        val out = ArrayList<Element>()
        walk(root, 0, out)
        return Snapshot(packageName, windowTitle, out)
    }

    private fun walk(node: AccessibilityNodeInfo?, depth: Int, out: MutableList<Element>) {
        if (node == null || depth > MAX_DEPTH || out.size >= MAX_NODES) return
        if (!node.isVisibleToUser) return
        val label = labelOf(node)
        if (label.isNotEmpty() || node.isEditable || node.isClickable) {
            out.add(element(node, label))
        }
        for (i in 0 until node.childCount) {
            walk(node.getChild(i), depth + 1, out)
        }
    }

    /** The words a person would use for this node: its text, else its description. */
    fun labelOf(node: AccessibilityNodeInfo): String {
        val raw = node.text?.toString()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            ?: node.hintText?.toString().orEmpty()
        return raw.replace(Regex("\\s+"), " ").trim().take(120)
    }

    private fun element(node: AccessibilityNodeInfo, label: String): Element {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return Element(
            label = label,
            viewId = node.viewIdResourceName.orEmpty(),
            className = node.className?.toString().orEmpty(),
            clickable = node.isClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            bounds = rect
        )
    }

    /** The live node for a label, looked up at the moment of the action. */
    fun findNode(root: AccessibilityNodeInfo?, name: String): AccessibilityNodeInfo? {
        val want = name.trim().lowercase()
        if (root == null || want.isEmpty()) return null
        var exact: AccessibilityNodeInfo? = null
        var loose: AccessibilityNodeInfo? = null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < MAX_NODES) {
            val node = queue.removeFirst()
            seen++
            if (!node.isVisibleToUser) continue
            val label = labelOf(node).lowercase()
            if (label == want) {
                if (exact == null || (node.isClickable && exact?.isClickable == false)) exact = node
            } else if (loose == null && label.contains(want)) {
                loose = node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return exact ?: loose
    }

    fun firstScrollable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < MAX_NODES) {
            val node = queue.removeFirst()
            seen++
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    /** The focused field, else the first one on screen. */
    fun editable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        var first: AccessibilityNodeInfo? = null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < MAX_NODES) {
            val node = queue.removeFirst()
            seen++
            if (node.isEditable) {
                if (node.isFocused) return node
                if (first == null) first = node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return first
    }
}
