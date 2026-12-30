package dev.saptam.sightsmith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules that can be tested without a phone: the local grammar, the validation
 * and the digest. Everything that needs a screen is checked on the device.
 */
class LocalGrammarTest {

    @Test
    fun scrollDownAndUp() {
        val down = LocalGrammar.parse("scroll down")
        assertNotNull(down)
        assertEquals(Actions.SCROLL, down!!.type)
        assertEquals(1, down.dy)

        val up = LocalGrammar.parse("up 3")
        assertNotNull(up)
        assertEquals(-3, up!!.dy)
    }

    @Test
    fun openAnApp() {
        val action = LocalGrammar.parse("Open WhatsApp")
        assertNotNull(action)
        assertEquals(Actions.OPEN, action!!.type)
        assertEquals("WhatsApp", action.target?.name)
    }

    @Test
    fun clickANamedControl() {
        val action = LocalGrammar.parse("tap Display")
        assertNotNull(action)
        assertEquals(Actions.CLICK, action!!.type)
        assertEquals("Display", action.target?.name)
    }

    @Test
    fun typeKeepsTheWordsAsWritten() {
        val action = LocalGrammar.parse("type Hello there, 2 coffees")
        assertNotNull(action)
        assertEquals(Actions.TYPE, action!!.type)
        assertEquals("Hello there, 2 coffees", action.text)
    }

    @Test
    fun pressBackAndGlobalWords() {
        assertEquals("back", LocalGrammar.parse("press back")!!.combo)
        assertEquals("home", LocalGrammar.parse("home")!!.combo)
        assertEquals("recents", LocalGrammar.parse("recents")!!.combo)
    }

    @Test
    fun waitTakesSeconds() {
        val action = LocalGrammar.parse("wait 2.5")
        assertNotNull(action)
        assertEquals(2.5, action!!.seconds, 0.001)
    }

    @Test
    fun stopIsLocal() {
        assertEquals(Actions.STOP, LocalGrammar.parse("stop")!!.type)
    }

    @Test
    fun anythingElseNeedsTheModel() {
        assertNull(LocalGrammar.parse("book me a cab to the station"))
        assertNull(LocalGrammar.parse("reply to the last message and say I am late"))
        assertNull(LocalGrammar.parse(""))
    }

    @Test
    fun aClickWithoutANameIsRefused() {
        val problem = Rules.check(Action(Actions.CLICK, target = Target(kind = "element", name = " ")))
        assertNotNull(problem)
    }

    @Test
    fun aClickOutsideTheScreenIsRefused() {
        val problem = Rules.check(
            Action(Actions.CLICK, target = Target(kind = "point", x = 5000, y = 10)),
            screenWidth = 1080, screenHeight = 2400
        )
        assertNotNull(problem)
    }

    @Test
    fun aPointOnTheScreenIsAllowed() {
        val problem = Rules.check(
            Action(Actions.CLICK, target = Target(kind = "point", x = 500, y = 900)),
            screenWidth = 1080, screenHeight = 2400
        )
        assertNull(problem)
    }

    @Test
    fun typingNothingIsRefused() {
        assertNotNull(Rules.check(Action(Actions.TYPE, text = "")))
        assertNotNull(Rules.check(Action(Actions.TYPE, text = "x".repeat(Actions.MAX_TEXT + 1))))
    }

    @Test
    fun aKeyAndroidCannotPressIsRefused() {
        assertNull(Rules.check(Action(Actions.KEY, combo = "back")))
        assertNotNull(Rules.check(Action(Actions.KEY, combo = "ctrl+s")))
    }

    @Test
    fun aWaitOverThirtySecondsIsRefused() {
        assertNull(Rules.check(Action(Actions.WAIT, seconds = 30.0)))
        assertNotNull(Rules.check(Action(Actions.WAIT, seconds = 31.0)))
    }

    @Test
    fun unknownActionsAreRefused() {
        assertNotNull(Rules.check(Action("teleport")))
    }

    @Test
    fun theDigestChangesWithTheScreen() {
        val one = NodeDigest.digest(listOf("Settings|com.android.settings|TextView|0,0,100,40"))
        val two = NodeDigest.digest(listOf("Display|com.android.settings|TextView|0,0,100,40"))
        assertTrue(one != two)
        assertEquals(16, one.length)
        assertEquals(one, NodeDigest.digest(listOf("Settings|com.android.settings|TextView|0,0,100,40")))
    }

    @Test
    fun anElementSignsItselfTheSameWayTwice() {
        val first = NodeDigest.digest(listOf("Save||Button|0,10,200,80"))
        val second = NodeDigest.digest(listOf("Save||Button|0,10,200,80"))
        assertEquals(first, second)
    }
}
