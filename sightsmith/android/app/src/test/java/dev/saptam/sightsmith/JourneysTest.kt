package dev.saptam.sightsmith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The named journeys: what a person says, and the one action it becomes. */
class JourneysTest {

    @Test
    fun aPlainAlarmBecomesAnAlarm() {
        val steps = Journeys.expand("set an alarm for 7:30")!!
        assertEquals(1, steps.size)
        assertEquals(Actions.INTENT, steps[0].type)
        assertEquals(Actions.SET_ALARM, steps[0].combo)
        assertEquals("hour=7&minutes=30&skip_ui=true", steps[0].text)
    }

    @Test
    fun theWaysPeopleSayAMorningTime() {
        assertEquals(6, Journeys.clockTime("6 45 am")!!.hour)
        assertEquals(45, Journeys.clockTime("6 45 am")!!.minute)
        assertEquals(18, Journeys.clockTime("6:45 pm")!!.hour)
        assertEquals(12, Journeys.clockTime("12 pm")!!.hour)
        assertEquals(0, Journeys.clockTime("12 am")!!.hour)
        assertEquals(7, Journeys.clockTime("7.30")!!.hour)
        assertEquals(30, Journeys.clockTime("7.30")!!.minute)
        assertEquals(19, Journeys.clockTime("19:05")!!.hour)
    }

    @Test
    fun wakeMeAtIsTheSameJourney() {
        val steps = Journeys.expand("wake me at 5:55")!!
        assertEquals("hour=5&minutes=55&skip_ui=true", steps[0].text)
    }

    @Test
    fun timersReadInMinutesAndSeconds() {
        assertEquals(600, Journeys.duration("10 minutes"))
        assertEquals(90, Journeys.duration("90 seconds"))
        assertEquals(3600, Journeys.duration("1 hour"))
        assertEquals(1800, Journeys.duration("half an hour"))
        assertNull(Journeys.duration("a while"))
    }

    @Test
    fun aTimerBecomesATimer() {
        val steps = Journeys.expand("set a timer for 10 minutes")!!
        assertEquals(Actions.SET_TIMER, steps[0].combo)
        assertEquals("length=600&skip_ui=true", steps[0].text)
    }

    @Test
    fun halfUnderstoodRequestsAreNotGuessedAt() {
        assertNull(Journeys.expand("set an alarm for half seven"))
        assertNull(Journeys.expand("set an alarm for 25:00"))
        assertNull(Journeys.expand("set a timer for a bit"))
        assertNull(Journeys.expand("open WhatsApp"))
    }

    @Test
    fun lockingIsOneStepWithNothingToGrant() {
        for (said in listOf("lock the screen", "lock my phone", "screen off", "turn off the screen")) {
            val steps = Journeys.expand(said)
            assertNotNull(said, steps)
            assertEquals(Actions.LOCK, steps!![0].type)
            assertNull(Rules.check(steps[0]))
        }
        assertNull(Journeys.expand("lock the door"))
    }

    @Test
    fun onlyTheTwoIntentsAreAllowed() {
        val alarm = Journeys.expand("set an alarm for 7:30")!!
        assertNull(Rules.check(alarm[0]))
        val rogue = Action(Actions.INTENT, combo = "android.intent.action.CALL", text = "tel:1")
        assertNotNull(Rules.check(rogue))
    }
}
