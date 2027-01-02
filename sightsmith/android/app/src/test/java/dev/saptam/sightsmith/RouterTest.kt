package dev.saptam.sightsmith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The router decides who answers, and the marker says so. */
class RouterTest {

    private val phone = "Qwen2.5 0.5B"
    private val cloud = "Gemini"

    @Test
    fun offlineModeStaysOnThePhone() {
        val choice = Router.choose(Mode.OFFLINE, cloud, phone, reachable = true, offlineUsable = true)!!
        assertTrue(choice.offline)
        assertEquals(phone, choice.label)
    }

    @Test
    fun offlineModeFallsBackOnlyWhenThereIsNoModel() {
        val choice = Router.choose(Mode.OFFLINE, cloud, null, reachable = true, offlineUsable = true)!!
        assertFalse(choice.offline)
        assertEquals(cloud, choice.label)
    }

    @Test
    fun onlineModeStaysOnTheNetwork() {
        val choice = Router.choose(Mode.ONLINE, cloud, phone, reachable = true, offlineUsable = true)!!
        assertFalse(choice.offline)
        assertEquals(cloud, choice.label)
    }

    @Test
    fun automaticPrefersThePhoneWhenItIsFastEnough() {
        val choice = Router.choose(Mode.AUTOMATIC, cloud, phone, reachable = true, offlineUsable = true)!!
        assertTrue(choice.offline)
    }

    @Test
    fun automaticMovesToTheNetworkWhenThePhoneIsTooSlow() {
        val choice = Router.choose(Mode.AUTOMATIC, cloud, phone, reachable = true, offlineUsable = false)!!
        assertFalse(choice.offline)
        assertEquals(cloud, choice.label)
    }

    @Test
    fun automaticKeepsTheSlowModelWhenThereIsNoNetwork() {
        val choice = Router.choose(Mode.AUTOMATIC, cloud, phone, reachable = false, offlineUsable = false)!!
        assertTrue(choice.offline)
    }

    @Test
    fun automaticUsesTheNetworkWhenNothingIsDownloaded() {
        val choice = Router.choose(Mode.AUTOMATIC, cloud, null, reachable = true, offlineUsable = false)!!
        assertFalse(choice.offline)
    }

    @Test
    fun withNothingAvailableThereIsNoChoice() {
        assertNull(Router.choose(Mode.ONLINE, null, null, reachable = true, offlineUsable = false))
        assertNull(Router.choose(Mode.OFFLINE, null, null, reachable = true, offlineUsable = false))
        assertNull(Router.choose(Mode.AUTOMATIC, null, null, reachable = true, offlineUsable = false))
    }

    @Test
    fun theMarkerNamesTheModelAndWhereItRan() {
        val onPhone = Router.choose(Mode.OFFLINE, cloud, phone, reachable = true, offlineUsable = true)!!
        assertEquals("Answered by Qwen2.5 0.5B, on this phone.", onPhone.marker())
        val online = Router.choose(Mode.ONLINE, cloud, phone, reachable = true, offlineUsable = true)!!
        assertEquals("Answered by Gemini, over the network.", online.marker())
    }

    @Test
    fun anEmptyLabelIsNotAModel() {
        assertNull(Router.choose(Mode.AUTOMATIC, "  ", "", reachable = true, offlineUsable = true))
    }
}
