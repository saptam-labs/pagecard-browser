package dev.saptam.sightsmith

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.widget.ImageView

/**
 * The glass backdrop.
 *
 * A soft gradient is drawn once, at an eighth of the screen, and scaled up: on any
 * phone that upscale is already a blur, and it costs one bitmap of a few kilobytes.
 * Where the platform has a real blur (Android 12 and up) it is applied on top, and it
 * is switched off whenever the app is not in front, so an idle app costs nothing.
 *
 * No image library, no bundled asset: the APK stays small.
 */
object Backdrop {

    fun paint(view: ImageView, width: Int, height: Int, accent: Int) {
        val w = (width / 8).coerceIn(64, 480)
        val h = (height / 8).coerceIn(64, 960)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#0B0E13"))

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            w * 0.22f, h * 0.18f, w * 0.9f, accent, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        paint.shader = RadialGradient(
            w * 0.9f, h * 0.8f, w * 0.95f,
            Color.parseColor("#3D6FA8"), Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        paint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.parseColor("#26000000"), Color.parseColor("#7A000000"), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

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
