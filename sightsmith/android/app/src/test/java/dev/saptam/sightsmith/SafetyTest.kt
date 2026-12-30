package dev.saptam.sightsmith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The safety gate: what is refused outright, what needs a yes, and what passes.
 */
class SafetyTest {

    private fun click(name: String) = Action(Actions.CLICK, target = Target(kind = "element", name = name))

    @Test
    fun aPasswordManagerIsNeverTouched() {
        assertNotNull(Safety.screenBlocked("com.x8bit.bitwarden", "Vault"))
        assertNotNull(Safety.screenBlocked("com.onepassword.android", "1Password"))
        assertNull(Safety.screenBlocked("com.whatsapp", "WhatsApp"))
    }

    @Test
    fun aCredentialScreenIsRefused() {
        assertNotNull(Safety.screenBlocked("com.android.chrome", "Sign in to your account"))
        assertNotNull(Safety.screenBlocked("com.android.settings", "Screen lock password"))
    }

    @Test
    fun deletingNeedsAYes() {
        val decision = Safety.check(click("Delete"), "com.whatsapp", "WhatsApp")
        assertTrue(decision.allowed)
        assertTrue(decision.needsConfirm)
    }

    @Test
    fun payingNeedsAYes() {
        val decision = Safety.check(click("Pay now"), "com.example.shop", "Cart")
        assertTrue(decision.needsConfirm)
    }

    @Test
    fun sendingNeedsAYesInOtherLanguagesToo() {
        assertTrue(Safety.check(click("Send"), "com.whatsapp", "Chat").needsConfirm)
        assertTrue(Safety.check(click("Enviar"), "com.whatsapp", "Chat").needsConfirm)
        assertTrue(Safety.check(click("भेजें"), "com.whatsapp", "Chat").needsConfirm)
        assertTrue(Safety.check(click("删除"), "com.android.settings", "Files").needsConfirm)
    }

    @Test
    fun openingAnAppIsFine() {
        val action = Action(Actions.OPEN, target = Target(kind = "app", name = "WhatsApp"))
        val decision = Safety.check(action, "dev.saptam.sightsmith", "Sightsmith")
        assertTrue(decision.allowed)
        assertFalse(decision.needsConfirm)
    }

    @Test
    fun aBlockedScreenWinsOverAnInnocentAction() {
        val action = Action(Actions.OPEN, target = Target(kind = "app", name = "Chrome"))
        val decision = Safety.check(action, "com.android.chrome", "Log in")
        assertFalse(decision.allowed)
        assertEquals("this screen looks like a credential or payment screen", decision.reason)
    }
}

class SafetyNormalisationTest {

    @Test
    fun aZeroWidthSpaceDoesNotWalkPastTheGate() {
        val sneaky = "de\u200Blete"
        val decision = Safety.check(
            Action(Actions.CLICK, target = Target(kind = "element", name = sneaky)),
            "com.whatsapp", "Chat"
        )
        assertTrue(decision.needsConfirm)
    }

    @Test
    fun normaliseLeavesOrdinaryTextAlone() {
        assertEquals("delete", Safety.normalise("Delete"))
        assertEquals("भेजें", Safety.normalise("भेजें"))
    }
}
