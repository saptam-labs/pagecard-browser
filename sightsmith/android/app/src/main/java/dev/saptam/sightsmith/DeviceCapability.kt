package dev.saptam.sightsmith

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs

/**
 * What this phone actually is, read from the system and reported as it is.
 *
 * No permission is needed for any of it, and nothing here claims more than the device
 * says: there is no public API that tells an app whether an NPU will be fast, so the
 * app does not pretend to know.
 */
data class DeviceCapability(
    val totalRamMb: Int,
    val availableRamMb: Int,
    val cores: Int,
    val abi: String,
    val soc: String,
    val sdk: Int,
    val freeStorageMb: Int,
    val lowRamDevice: Boolean
) {
    fun summary(): String =
        "$totalRamMb MB RAM ($availableRamMb MB free), $cores cores, $abi, Android $sdk, " +
            "chipset $soc, $freeStorageMb MB storage free"

    companion object {
        fun read(context: Context): DeviceCapability {
            val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            activity.getMemoryInfo(info)
            val stat = StatFs(context.filesDir.absolutePath)
            val soc = if (Build.VERSION.SDK_INT >= 31) {
                Build.SOC_MODEL.ifBlank { Build.HARDWARE }
            } else {
                Build.HARDWARE
            }
            return DeviceCapability(
                totalRamMb = (info.totalMem / (1024L * 1024L)).toInt(),
                availableRamMb = (info.availMem / (1024L * 1024L)).toInt(),
                cores = Runtime.getRuntime().availableProcessors(),
                abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
                soc = soc,
                sdk = Build.VERSION.SDK_INT,
                freeStorageMb = (stat.availableBytes / (1024L * 1024L)).toInt(),
                lowRamDevice = activity.isLowRamDevice
            )
        }
    }
}

/** One open-weight model that can be downloaded and run on the phone itself. */
data class OfflineModel(
    val name: String,
    val repo: String,
    val file: String,
    val sizeMb: Int,
    val quant: String,
    val licence: String
)

data class OfflineTier(
    val minRamMb: Int,
    val model: OfflineModel,
    val can: String,
    val cannot: String
)

/**
 * Which model a phone can carry, and what that model is honestly good for.
 *
 * The sizes are the real file sizes from the Hugging Face repositories, in megabytes,
 * checked against the trees rather than remembered.
 */
object OfflineTiers {

    val TIERS = listOf(
        OfflineTier(
            minRamMb = 12 * 1024,
            model = OfflineModel(
                "Qwen2.5 7B Instruct",
                "bartowski/Qwen2.5-7B-Instruct-GGUF",
                "Qwen2.5-7B-Instruct-Q4_K_M.gguf",
                4683, "Q4_K_M", "Apache-2.0"
            ),
            can = "short multi-step tasks, and it is slower than the cloud",
            cannot = "anything that needs a big screen read or a long plan"
        ),
        OfflineTier(
            minRamMb = 8 * 1024,
            model = OfflineModel(
                "Llama 3.2 3B Instruct",
                "bartowski/Llama-3.2-3B-Instruct-GGUF",
                "Llama-3.2-3B-Instruct-Q4_0.gguf",
                1922, "Q4_0", "Llama 3.2 community licence"
            ),
            can = "one step at a time: pick the control from a short list",
            cannot = "plan a five-step task, or read a dense screen"
        ),
        OfflineTier(
            minRamMb = 6 * 1024,
            model = OfflineModel(
                "Llama 3.2 1B Instruct",
                "bartowski/Llama-3.2-1B-Instruct-GGUF",
                "Llama-3.2-1B-Instruct-Q4_0.gguf",
                773, "Q4_0", "Llama 3.2 community licence"
            ),
            can = "short single-step commands on a simple screen",
            cannot = "much else, and it gets confused by long element lists"
        ),
        OfflineTier(
            minRamMb = 0,
            model = OfflineModel(
                "Qwen2.5 0.5B Instruct",
                "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
                "qwen2.5-0.5b-instruct-q4_k_m.gguf",
                491, "Q4_K_M", "Apache-2.0"
            ),
            can = "the simplest single step, on a small screen",
            cannot = "anything beyond that"
        )
    )

    fun forDevice(ramMb: Int): OfflineTier =
        TIERS.first { ramMb >= it.minRamMb }

    /** The next smaller model, for when the phone measures slower than its specs said. */
    fun nextBelow(tier: OfflineTier): OfflineTier? {
        val index = TIERS.indexOfFirst { it.model.repo == tier.model.repo }
        return if (index >= 0) TIERS.getOrNull(index + 1) else null
    }

    fun byRepo(repo: String): OfflineTier? = TIERS.firstOrNull { it.model.repo == repo }

    /** The model fits only if it fits twice: the file, plus room to work. */
    fun fits(freeStorageMb: Int, model: OfflineModel): Boolean =
        freeStorageMb > model.sizeMb * 2

    fun storageLine(freeStorageMb: Int, model: OfflineModel): String = when {
        fits(freeStorageMb, model) -> "Enough room for it: ${model.sizeMb} MB download, " +
            "and this phone has ${freeStorageMb} MB free."
        freeStorageMb > model.sizeMb -> "It would only just fit: ${model.sizeMb} MB on " +
            "${freeStorageMb} MB free, which leaves no room to work."
        else -> "Not enough room: it needs ${model.sizeMb} MB and this phone has " +
            "$freeStorageMb MB free."
    }
}
