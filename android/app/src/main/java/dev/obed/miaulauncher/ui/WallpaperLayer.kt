package dev.obed.miaulauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.view.View

/**
 * Fondo de pantalla dibujado por el launcher (cuando se puede leer). Permite el desenfoque
 * progresivo que sigue al dedo (Spotlight, menú Haptic Touch) sin depender de que el teléfono
 * soporte el desenfoque entre ventanas: se funde la imagen nítida con su copia desenfocada.
 */
class WallpaperLayer(ctx: Context) : View(ctx) {
    /** 0 = nítido, 1 = totalmente desenfocado. */
    var blur = 0f
        set(v) { val c = v.coerceIn(0f, 1f); if (c != field) { field = c; invalidate() } }
    /** Oscurecido del fondo (0..1). */
    var dim = 0f
        set(v) { if (v != field) { field = v; invalidate() } }
    /** Oscurecido extra temporal (menús). */
    var extraDim = 0f
        set(v) { if (v != field) { field = v; invalidate() } }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val m = Matrix()
    private val listener: () -> Unit = { invalidate() }

    val drawsWallpaper get() = Glass.sharp != null

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Glass.addListener(listener) }
    override fun onDetachedFromWindow() { Glass.removeListener(listener); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val sharp = Glass.sharp
        val blurred = Glass.blurred
        if (sharp != null) {
            m.setScale(width / sharp.width.toFloat(), height / sharp.height.toFloat())
            paint.alpha = 255
            if (blur < 0.999f) c.drawBitmap(sharp, m, paint)
            if (blurred != null && blur > 0.001f) {
                m.setScale(width / blurred.width.toFloat(), height / blurred.height.toFloat())
                paint.alpha = (blur * 255).toInt()
                c.drawBitmap(blurred, m, paint)
            }
        }
        val d = (dim + extraDim * (1f - dim)).coerceIn(0f, 0.95f)
        if (d > 0f) c.drawColor(Color.argb((d * 255).toInt(), 0, 0, 0))
    }
}
