package dev.saptam.sightsmith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineTierTest {

    @Test
    fun tiersPickByRam() {
        assertEquals("Qwen2.5 0.5B Instruct", OfflineTiers.forDevice(4 * 1024).model.name)
        assertEquals("Llama 3.2 1B Instruct", OfflineTiers.forDevice(6 * 1024).model.name)
        assertEquals("Llama 3.2 3B Instruct", OfflineTiers.forDevice(8 * 1024).model.name)
        assertEquals("Qwen2.5 7B Instruct", OfflineTiers.forDevice(16 * 1024).model.name)
    }

    @Test
    fun aSmallPhoneDoesNotGetAThreeBModel() {
        assertFalse(OfflineTiers.forDevice(4096).model.name.contains("3B"))
    }

    @Test
    fun theModelMustFitTwiceOver() {
        val model = OfflineTiers.forDevice(8 * 1024).model
        assertTrue(OfflineTiers.fits(model.sizeMb * 3, model))
        assertFalse(OfflineTiers.fits(model.sizeMb + 10, model))
        assertTrue(OfflineTiers.storageLine(model.sizeMb + 10, model).startsWith("It would only just fit"))
    }
}
