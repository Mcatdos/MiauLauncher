package dev.obed.miaulauncher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.core.graphics.ColorUtils
import dev.obed.miaulauncher.dp

/**
 * Apertura de apps estilo iOS dibujada por el propio launcher: el ícono crece hasta llenar la pantalla
 * y, ya cubierta, se lanza la app con un fundido. One UI ignora a menudo las animaciones que un launcher
 * de terceros pide al sistema (ActivityOptions), así que esta se ve siempre.
 * Al volver al launcher hace el camino inverso hasta el ícono.
 */
class LaunchOverlay(ctx: Context, private val backdrop: Backdrop) : View(ctx) {
    private val from = RectF()
    private val cur = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var icon: Bitmap? = null
    private var iconRadius = 0f
    private var onCovered: (() -> Unit)? = null
    /** true mientras la app lanzada está (o debería estar) encima. */
    var covering = false; private set
    /** true entre el toque y el momento de lanzar la app. */
    val pending get() = onCovered != null

    private val progress = Motion.Value(0f) { p -> update(p) }

    init { visibility = GONE }

    /** [rect] en coordenadas de esta vista; [bmp] es el ícono tal como se ve. */
    fun open(rect: RectF, bmp: Bitmap?, radius: Float, covered: () -> Unit) {
        from.set(rect); icon = bmp; iconRadius = radius
        fill.color = bmp?.let { tone(it) } ?: Color.rgb(40, 40, 46)
        onCovered = covered
        covering = true
        visibility = VISIBLE
        progress.snap(0f)
        progress.animateTo(1f)
    }

    /** Vuelve hacia [target] (el ícono, si sigue a la vista) y desaparece. */
    fun close(target: RectF?) {
        onCovered = null
        covering = false
        if (visibility != VISIBLE) return
        if (target != null) from.set(target)
        else from.set(width / 2f - 24.dp, height / 2f - 24.dp, width / 2f + 24.dp, height / 2f + 24.dp)
        progress.animateTo(0f, damping = Motion.DAMPING_NONE) { hideNow() }
    }

    fun hideNow() {
        onCovered = null
        covering = false
        progress.cancel()
        visibility = GONE
        icon = null
        backdrop.release()
    }

    private fun update(p: Float) {
        backdrop.focus(p.coerceIn(0f, 1f))
        if (p >= 0.9f) onCovered?.let { onCovered = null; it() }
        invalidate()
    }

    /** Mientras se abre una app, los toques no llegan al escritorio (abrirían otra a la vez). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent) = covering

    override fun onDraw(c: Canvas) {
        // Geometría sin rebote más allá de la pantalla; el rebote se nota en el ícono.
        val p = progress.value.coerceIn(0f, 1f)
        val w = width.toFloat(); val h = height.toFloat()
        cur.set(lerp(from.left, 0f, p), lerp(from.top, 0f, p), lerp(from.right, w, p), lerp(from.bottom, h, p))
        val r = lerp(iconRadius, 0f, p * p)
        fill.alpha = (255 * (p * 4f).coerceAtMost(1f)).toInt()
        c.drawRoundRect(cur, r, r, fill)
        icon?.let { b ->
            // El ícono crece un poco y se desvanece en la primera mitad, como en iOS.
            val a = (1f - p / 0.55f).coerceIn(0f, 1f)
            if (a <= 0f) return
            val s = from.width() * (1f + 0.6f * progress.value.coerceAtLeast(0f))
            val cx = cur.centerX(); val cy = cur.centerY()
            bmpPaint.alpha = (a * 255).toInt()
            c.drawBitmap(b, null, RectF(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f), bmpPaint)
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Color medio del ícono, opaco y sin extremos (para que la tarjeta no sea negra ni blanca puras). */
    private fun tone(b: Bitmap): Int {
        // Promedio real de una copia pequeña: reducir a 1×1 de golpe solo mira el píxel del centro (el dibujo, no el fondo).
        val small = Bitmap.createScaledBitmap(b, 16, 16, true)
        var n = 0; var r = 0; var g = 0; var bl = 0
        for (y in 0 until 16) for (x in 0 until 16) {
            val p = small.getPixel(x, y)
            if (Color.alpha(p) > 128) { n++; r += Color.red(p); g += Color.green(p); bl += Color.blue(p) }
        }
        val px = if (n == 0) Color.rgb(40, 40, 46) else Color.rgb(r / n, g / n, bl / n)
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(px, hsl)
        hsl[2] = hsl[2].coerceIn(0.18f, 0.82f)
        return ColorUtils.HSLToColor(hsl)
    }

    companion object {
        /** Zona del ícono dentro de [v]; si no es un ícono (campo de texto, fila), un cuadro centrado. */
        private fun iconArea(v: View) = (v as? AppIconView)?.iconRect?.takeIf { it.width() > 0 } ?: run {
            val s = minOf(v.width, v.height); val l = (v.width - s) / 2; val t = (v.height - s) / 2
            android.graphics.Rect(l, t, l + s, t + s)
        }

        /** Rectángulo del ícono de [v] en coordenadas de [relativeTo]. */
        fun rectOf(v: View, relativeTo: View): RectF {
            val r = iconArea(v)
            val loc = IntArray(2).also { v.getLocationOnScreen(it) }
            val me = IntArray(2).also { relativeTo.getLocationOnScreen(it) }
            // Incluye la escala del toque (el ícono puede estar hundido).
            val sx = v.scaleX; val sy = v.scaleY
            val l = loc[0] - me[0] + r.left * sx; val t = loc[1] - me[1] + r.top * sy
            return RectF(l, t, l + r.width() * sx, t + r.height() * sy)
        }

        /** Captura el ícono de [v] (sin la etiqueta). */
        fun snapshot(v: AppIconView): Bitmap? {
            val r = iconArea(v)
            if (r.width() <= 0) return null
            return runCatching {
                Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888).also { bmp ->
                    val cv = Canvas(bmp); cv.translate(-r.left.toFloat(), -r.top.toFloat()); v.draw(cv)
                }
            }.getOrNull()
        }
    }
}
