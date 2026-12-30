package dev.saptam.sightsmith

import java.security.MessageDigest

/**
 * A digest of what is on screen, and the one rule that matters: no change means
 * nothing is reported as done.
 *
 * This is frame_digest() and screen_changed() from sightsmith.py, over named
 * elements instead of pixels. A named tree is a stricter witness than a screenshot:
 * a tap that opens the same-looking screen still moves nothing, and the step is
 * reported as unchanged.
 */
object NodeDigest {
    fun digest(signatures: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (line in signatures) {
            md.update(line.toByteArray(Charsets.UTF_8))
            md.update('\n'.code.toByte())
        }
        val bytes = md.digest()
        val hex = StringBuilder()
        for (i in 0 until 8) {
            hex.append(String.format("%02x", bytes[i]))
        }
        return hex.toString()
    }
}
