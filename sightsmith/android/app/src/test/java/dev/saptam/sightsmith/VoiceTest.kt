package dev.saptam.sightsmith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wording side of voice: what comes back from the recogniser, and what a yes sounds like. */
class VoiceTest {

    @Test
    fun aTranscriptIsTidiedIntoOneLine() {
        assertEquals("open WhatsApp", Spoken.clean("  open   WhatsApp.  "))
        assertEquals("send a message to Amma", Spoken.clean("\nsend a message to Amma\n"))
    }

    @Test
    fun invisibleCharactersDoNotSurvive() {
        assertEquals("open Settings", Spoken.clean("open\u200BSettings\uFEFF"))
    }

    @Test
    fun anEmptyTranscriptStaysEmpty() {
        assertEquals("", Spoken.clean(null))
        assertEquals("", Spoken.clean("   "))
    }

    @Test
    fun aLongAnswerIsCutAtAWord() {
        val long = "Done: " + "the screen changed and the next thing happened. ".repeat(12)
        val spoken = Spoken.forSpeech(long, 80)
        assertTrue(spoken.length <= 81)
        assertTrue("cut mid word: $spoken", spoken.endsWith("."))
        assertFalse(spoken.contains("  "))
    }

    @Test
    fun yesMeansYes() {
        for (said in listOf("yes", "Yes.", "yeah", "ok", "okay", "go ahead", "do it")) {
            assertTrue(said, YesNo.yes(Spoken.clean(said)))
        }
    }

    @Test
    fun noMeansNo() {
        for (said in listOf("no", "No.", "nope", "stop", "cancel", "not now")) {
            assertFalse(said, YesNo.yes(Spoken.clean(said)))
        }
    }

    @Test
    fun anythingElseFailsClosed() {
        assertFalse(YesNo.yes("what time is it"))
        assertFalse(YesNo.yes(""))
    }
}
