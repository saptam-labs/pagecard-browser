package dev.saptam.sightsmith

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The first screen is built from files that ship inside the APK: two faces and the
 * prompt. A build once went green without them - it compiled and would have crashed
 * on launch - so these checks exist to make that impossible to repeat quietly.
 */
class BundledFilesTest {

    private val assets = File("src/main/assets")

    @Test
    fun theAssetsFolderIsThereAndNotEmpty() {
        assertTrue("assets folder is missing: ${assets.absolutePath}", assets.isDirectory)
        val files = assets.listFiles()?.filter { it.isFile && it.length() > 0 } ?: emptyList()
        assertTrue("assets folder is empty", files.isNotEmpty())
    }

    @Test
    fun thePromptIsBundledAndNamesTheApp() {
        val prompt = File(assets, "system-prompt.txt")
        assertTrue("system-prompt.txt is missing or empty", prompt.isFile && prompt.length() > 0)
        val text = prompt.readText()
        assertTrue("prompt does not name the app", text.contains("Sightsmith"))
        assertTrue("prompt does not name the package", text.contains("dev.saptam.sightsmith"))
    }

    @Test
    fun bothFacesAreBundled() {
        for (name in listOf("display.ttf", "reading.ttf")) {
            val face = File(assets, name)
            assertTrue("$name is missing", face.isFile)
            assertTrue("$name looks empty", face.length() > 10_000)
        }
    }
}

/**
 * The screen itself, opened the way the phone opens it. If the bundled files were
 * missing, this is where the crash would show up instead of on the person's phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirstScreenTest {

    @Test
    fun theFirstScreenOpens() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val content = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
        assertTrue("the first screen has no content", content.childCount > 0)
    }
}
