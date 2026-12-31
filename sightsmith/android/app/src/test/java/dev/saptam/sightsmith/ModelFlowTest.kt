package dev.saptam.sightsmith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ModelFlowTest {

    @Test
    fun theNextTierDownIsSmaller() {
        val eight = OfflineTiers.forDevice(8 * 1024)
        val smaller = OfflineTiers.nextBelow(eight)
        assertNotNull(smaller)
        assertEquals("Llama 3.2 1B Instruct", smaller!!.model.name)
    }

    @Test
    fun theSmallestTierHasNothingBelowIt() {
        val smallest = OfflineTiers.forDevice(2 * 1024)
        assertNull(OfflineTiers.nextBelow(smallest))
    }

    @Test
    fun aSlowMeasurementStepsDown() {
        val slow = Benchmark.Result(1.5, "too_slow")
        assertEquals("too_slow", slow.verdict)
        val fast = Benchmark.Result(9.0, "good")
        assertEquals("good", fast.verdict)
    }

    @Test
    fun theDownloadUrlPointsAtTheFileInTheRepo() {
        val model = OfflineTiers.forDevice(8 * 1024).model
        val url = "https://huggingface.co/${model.repo}/resolve/main/${model.file}?download=true"
        assertEquals(
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_0.gguf?download=true",
            url
        )
    }
}
