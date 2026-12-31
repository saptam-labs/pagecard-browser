package dev.saptam.sightsmith

/**
 * A model that runs on the phone itself.
 *
 * The interface is small on purpose: load a file, answer a prompt, report how fast it
 * ran. The llama.cpp build sits behind it, and if the native library is not in this
 * build the app says so instead of crashing.
 */
interface LocalEngine {
    fun load(modelPath: String): Boolean
    fun generate(prompt: String, maxTokens: Int): String
    fun tokensPerSecond(): Double
    fun close()
}

/** llama.cpp through a thin JNI shim, built for arm64 only. */
class LlamaCppEngine : LocalEngine {

    private var handle: Long = 0L

    override fun load(modelPath: String): Boolean {
        if (!available) return false
        handle = nativeLoad(modelPath)
        return handle != 0L
    }

    override fun generate(prompt: String, maxTokens: Int): String {
        if (handle == 0L) return ""
        return nativeGenerate(handle, prompt, maxTokens)
    }

    override fun tokensPerSecond(): Double = if (handle == 0L) 0.0 else nativeTokensPerSecond(handle)

    override fun close() {
        if (handle != 0L) {
            nativeFree(handle)
            handle = 0L
        }
    }

    private external fun nativeLoad(path: String): Long
    private external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int): String
    private external fun nativeTokensPerSecond(handle: Long): Double
    private external fun nativeFree(handle: Long)

    companion object {
        /** False when this build has no native library: the screen says so, plainly. */
        val available: Boolean by lazy {
            try {
                System.loadLibrary("sightsmith_llama")
                true
            } catch (exc: Throwable) {
                false
            }
        }
    }
}

/**
 * A short run on the real device, because the spec sheet cannot promise "without lag".
 *
 * If the measured speed is worse than the tier suggested, the app steps down a tier and
 * says which model it is actually running and what it measured.
 */
object Benchmark {

    const val PROMPT = "Reply with one short sentence: which control opens settings?"
    const val TOKENS = 24
    const val GOOD = 6.0
    const val USABLE = 3.0

    class Result(val tokensPerSecond: Double, val verdict: String) {
        fun sentence(): String = when (verdict) {
            "good" -> "Measured %.1f tokens a second. That is comfortable.".format(tokensPerSecond)
            "usable" -> "Measured %.1f tokens a second. It works, but slowly.".format(tokensPerSecond)
            else -> "Measured %.1f tokens a second, which is too slow to use.".format(tokensPerSecond)
        }
    }

    fun run(engine: LocalEngine): Result {
        val started = System.currentTimeMillis()
        engine.generate(PROMPT, TOKENS)
        val seconds = ((System.currentTimeMillis() - started) / 1000.0).coerceAtLeast(0.001)
        val measured = engine.tokensPerSecond().takeIf { it > 0.0 } ?: (TOKENS / seconds)
        val verdict = when {
            measured >= GOOD -> "good"
            measured >= USABLE -> "usable"
            else -> "too_slow"
        }
        return Result(measured, verdict)
    }
}
