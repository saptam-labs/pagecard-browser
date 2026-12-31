package dev.saptam.sightsmith

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.widget.ImageView
import kotlin.math.hypot

/**
 * The backdrop, drawn rather than downloaded.
 *
 * Ours, and cheap: a fine dot lattice, two accent glows, and a set of concentric arcs
 * that read as a lens over the surface. It is drawn once at an eighth of the screen and
 * upscaled, which is already a blur on any phone; Android 12 and up adds a real one on
 * top, and it is switched off whenever the app is not in front.
 */
object Backdrop {

    fun paint(view: ImageView, width: Int, height: Int, accent: Int) {
        val w = (width / 8).coerceIn(64, 480)
        val h = (height / 8).coerceIn(64, 960)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#050506"))

        // two glows, one cool and one from the system accent
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Black base, with the accent only as a faint bloom so the glass has something
        // to sit on. Nothing here is a blue wash.
        val bloom = Color.argb(60, Color.red(accent), Color.green(accent), Color.blue(accent))
        paint.shader = RadialGradient(
            w * 0.18f, h * 0.10f, w * 0.9f, bloom, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = RadialGradient(
            w * 0.95f, h * 0.9f, w * 1.0f,
            Color.parseColor("#1A1A1E"), Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        // a fine dot lattice, the texture that makes it look printed rather than washed
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        dot.color = Color.parseColor("#26FFFFFF")
        val step = (w / 26f).coerceAtLeast(4f)
        var y = 0f
        var row = 0
        while (y < h) {
            var x = if (row % 2 == 0) 0f else step / 2f
            while (x < w) {
                canvas.drawCircle(x, y, 0.9f, dot)
                x += step
            }
            y += step
            row++
        }

        // concentric arcs: a lens, off centre, in two weights
        val cx = w * 0.86f
        val cy = h * 0.18f
        val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#33FFFFFF")
        }
        var radius = w * 0.18f
        var index = 0
        while (radius < hypot(w.toFloat(), h.toFloat())) {
            arc.strokeWidth = if (index % 3 == 0) 1.6f else 0.8f
            arc.color = if (index % 3 == 0) Color.parseColor("#40FFFFFF") else Color.parseColor("#22FFFFFF")
            canvas.drawCircle(cx, cy, radius, arc)
            radius += w * 0.075f
            index++
        }

        view.setImageBitmap(bitmap)
        view.scaleType = ImageView.ScaleType.CENTER_CROP
    }

    /** Real blur where the platform has it, nothing at all where it does not. */
    fun blur(view: View, on: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        view.setRenderEffect(
            if (on) RenderEffect.createBlurEffect(40f, 40f, Shader.TileMode.CLAMP) else null
        )
    }
}
