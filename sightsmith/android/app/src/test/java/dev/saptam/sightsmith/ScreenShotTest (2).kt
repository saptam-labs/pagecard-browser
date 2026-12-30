package dev.saptam.sightsmith

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ActivityScenario
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real screen on the JVM, through Robolectric's native graphics, so a
 * picture of the build can be looked at without a phone or an emulator. Test-only:
 * nothing here is in the APK.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenShotTest {

    private fun findScroll(view: View): android.widget.ScrollView? {
        if (view is android.widget.ScrollView) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findScroll(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findColumn(view: View): View? {
        if (view is android.widget.ScrollView) return view.getChildAt(0)
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findColumn(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    @Test
    fun renderTheMainScreen() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.onWindowFocusChanged(true)
                val width = 1080
                val height = 2340
                val decor = activity.window.decorView
                decor.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                )
                decor.layout(0, 0, width, height)
                // Start at the top of the screen, not wherever focus put the scroll.
                findScroll(decor)?.scrollTo(0, 0)
                val view = decor
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                val out = File(
                    System.getenv("SIGHTSMITH_SHOTS") ?: System.getProperty("java.io.tmpdir"),
                    "sightsmith-shots"
                )
                out.mkdirs()
                File(out, "main.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                // the backdrop, drawn behind the column, as its own picture
                val back = (decor as? android.view.ViewGroup)?.getChildAt(0)
                if (back is android.widget.ImageView) {
                    val bmp = Bitmap.createBitmap(width, 2340, Bitmap.Config.ARGB_8888)
                    back.measure(
                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY)
                    )
                    back.layout(0, 0, width, 2340)
                    back.draw(Canvas(bmp))
                    File(out, "backdrop.png").outputStream().use {
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
            }
        }
    }
}
