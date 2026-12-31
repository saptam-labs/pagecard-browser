package dev.saptam.sightsmith

import android.content.Context
import java.io.File

/**
 * The downloaded model on disk, and what the phone measured once it was there.
 *
 * Nothing here is bundled: the weights arrive only after the person has read the
 * licence and said yes.
 */
class ModelStore(context: Context) {

    private val prefs = context.getSharedPreferences("sightsmith", Context.MODE_PRIVATE)
    private val root: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "models")

    fun fileFor(model: OfflineModel): File = File(root, model.file)

    fun isReady(model: OfflineModel): Boolean {
        val file = fileFor(model)
        return file.exists() && file.length() > model.sizeMb * 900_000L
    }

    fun licenceAccepted(repo: String): Boolean = prefs.getBoolean("licence_$repo", false)

    fun acceptLicence(repo: String) {
        prefs.edit().putBoolean("licence_$repo", true).apply()
    }

    var chosenRepo: String
        get() = prefs.getString("chosen_model", "").orEmpty()
        set(value) {
            prefs.edit().putString("chosen_model", value).apply()
        }

    var measuredTokensPerSecond: Double
        get() = prefs.getFloat("measured_tps", 0f).toDouble()
        set(value) {
            prefs.edit().putFloat("measured_tps", value.toFloat()).apply()
        }

    fun downloadUrl(model: OfflineModel): String =
        "https://huggingface.co/${model.repo}/resolve/main/${model.file}?download=true"

    fun partFile(model: OfflineModel): File = File(root, model.file + ".part")

    fun prepare(): Boolean = root.mkdirs() || root.isDirectory
}
