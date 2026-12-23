package dev.obed.miaulauncher.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Choreographer
import android.view.View
import dev.obed.miaulauncher.dp
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * "Jiggle Mode" 2.0: cada ícono oscila con su propia fase y frecuencia (asíncrono, nunca al unísono).
 * Un solo reloj de Choreographer mueve todos; la amplitud entra y sale con el resorte estándar.
 */
object Jiggle {
    private class Phase(val phase: Float, val hz: Float, val degrees: Float)

    private val views = WeakHashMap<View, Phase>()
    var active = false; private set
    private var running = false
    /** Con el launcher fuera de la vista no se anima nada (Choreographer sigue dando cuadros en segundo plano). */
    var paused = false; set(v) { field = v; if (!v && views.isNotEmpty()) ensure() }
    private val amp = Motion.Value(0f, stiffness = Motion.STIFFNESS, damping = 1f) { invalidateAll() }
    val amplitude get() = amp.value

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (paused) { running = false; return }
            val t = now / 1e9f
            val a = amp.value
            for ((v, p) in views) v.rotation = a * p.degrees * sin(2f * PI.toFloat() * p.hz * t + p.phase)
            if (active || a > 0.001f) Choreographer.getInstance().postFrameCallback(this)
            else {
                running = false
                for (v in views.keys) v.rotation = 0f
                views.clear()
            }
        }
    }

    fun register(v: View) {
        if (!views.containsKey(v)) views[v] = Phase(Random.nextFloat() * 6.28f, 3.1f + Random.nextFloat() * 0.9f, 1.4f + Random.nextFloat() * 0.6f)
        if (active) ensure()
    }

    fun unregister(v: View) { views.remove(v); v.rotation = 0f }

    fun start() {
        active = true
        amp.animateTo(1f)
        ensure()
    }

    fun stop() {
        if (!active) return
        active = false
        amp.animateTo(0f)
        ensure()
    }

    private fun ensure() {
        if (running || paused) return
        running = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun invalidateAll() { for (v in views.keys) v.invalidate() }
}

/**
 * Adornos del modo edición dibujados por cada elemento (así giran con él):
 * botón (−) translúcido arriba a la izquierda y tirador de tamaño abajo a la derecha.
 */
object EditDecor {
    val minusRadius get() = 11f.dp
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f.dp; color = 0x66FFFFFF }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 2.2f.dp; color = 0xFF1C1C1E.toInt() }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 3.4f.dp; color = 0xF2FFFFFF.toInt() }
    private val arcShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 5.4f.dp; color = 0x33000000 }
    private val r = RectF()

    fun minusCenter(anchor: RectF) = anchor.left + 2f.dp to anchor.top + 2f.dp

    fun drawMinus(c: Canvas, anchor: RectF, amount: Float) {
        if (amount <= 0.01f) return
        val (cx, cy) = minusCenter(anchor)
        val rad = minusRadius * amount
        disc.color = 0xD9E5E5EA.toInt()
        disc.setShadowLayer(3f.dp, 0f, 1f.dp, 0x40000000)
        c.drawCircle(cx, cy, rad, disc)
        c.drawCircle(cx, cy, rad, ring)
        bar.alpha = (255 * amount).toInt()
        c.drawLine(cx - rad * 0.45f, cy, cx + rad * 0.45f, cy, bar)
    }

    fun drawResize(c: Canvas, anchor: RectF, amount: Float) {
        if (amount <= 0.01f) return
        val s = 16f.dp * amount
        r.set(anchor.right - s * 2f, anchor.bottom - s * 2f, anchor.right - 1f.dp, anchor.bottom - 1f.dp)
        c.drawArc(r, 10f, 70f, false, arcShadow)
        c.drawArc(r, 10f, 70f, false, arc)
    }

    fun hitsMinus(anchor: RectF, x: Float, y: Float): Boolean {
        val (cx, cy) = minusCenter(anchor)
        val rr = minusRadius * 1.9f
        return (x - cx) * (x - cx) + (y - cy) * (y - cy) < rr * rr
    }

    fun hitsResize(anchor: RectF, x: Float, y: Float) = x > anchor.right - 34f.dp && y > anchor.bottom - 34f.dp
}
