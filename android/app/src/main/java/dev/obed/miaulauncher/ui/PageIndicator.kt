package dev.obed.miaulauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.obed.miaulauncher.dp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Micro-píldora de cristal con los puntos de página. Mantenerla presionada o deslizar sobre ella
 * recorre las páginas al instante (como en iOS); la píldora crece con un resorte mientras se usa.
 */
class PageIndicator(ctx: Context) : View(ctx) {
    var count = 1; set(v) { field = v; requestLayout(); invalidate() }
    var position = 0f
        set(v) {
            field = v
            val n = stripCount
            // Al ir hacia la Biblioteca de apps la píldora se desvanece; en tira circular vuelve al acercarse a la primera página.
            val beyond = if (n > count) v - (count - 1) else 0f
            alpha = 1f - (if (wrap) minOf(beyond, n - v) else beyond).coerceIn(0f, 1f)
            invalidate()
        }
    /** Total de la tira (la Biblioteca cuenta pero no se dibuja). */
    var stripCount = 1
    /** La tira da la vuelta (scroll infinito). */
    var wrap = false
    var onScrub: ((Int) -> Unit)? = null
    /** true = micro-píldora de cristal (iOS); false = puntos o línea sueltos (clásico). */
    var pill = true; set(v) { field = v; background = if (v) glass else null; requestLayout(); invalidate() }
    /** Clásico: "dots" o "line". */
    var style = "dots"; set(v) { field = v; invalidate() }

    private val glass = GlassDrawable(this, Glass.Material.THIN, radius = -1f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val gap = 15f.dp
    private val dot = 3.4f.dp
    private val padH = 12f.dp
    private var scrubbing = false
    private var lastScrub = -1
    private var downX = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val longPress = Runnable { beginScrub() }

    init { background = glass; glass.border = true }

    override fun onMeasure(w: Int, h: Int) {
        if (!pill) { setMeasuredDimension(MeasureSpec.getSize(w), 22.dp); return }
        val width = (padH * 2 + gap * (count - 1).coerceAtLeast(0) + dot * 2).toInt()
        setMeasuredDimension(width, 26.dp)
    }

    override fun onDraw(c: Canvas) {
        if (count <= 1) return
        val n = stripCount.toFloat()
        var pos = position
        if (pos > count - 1) pos = if (pos > (count - 1 + n) / 2f) pos - n else count - 1f
        if (pos < 0f) pos = 0f
        val cy = height / 2f
        if (!pill && style == "line") {
            val w = width * 0.36f; val left = (width - w) / 2f
            p.color = 0x40FFFFFF
            r.set(left, cy - 1.5f.dp, left + w, cy + 1.5f.dp); c.drawRoundRect(r, 2f.dp, 2f.dp, p)
            p.color = 0xFFFFFFFF.toInt()
            val seg = w / count
            val x = left + pos.coerceIn(0f, count - 1f) * seg
            r.set(x, cy - 1.5f.dp, x + seg, cy + 1.5f.dp); c.drawRoundRect(r, 2f.dp, 2f.dp, p)
            return
        }
        val start = width / 2f - gap * (count - 1) / 2f
        p.color = 0x59FFFFFF
        for (i in 0 until count) c.drawCircle(start + i * gap, cy, dot, p)
        // Punto activo que se estira entre dos puntos durante el deslizamiento.
        val clamped = pos.coerceIn(0f, count - 1f)
        val i = floor(clamped).toInt(); val f = clamped - i
        val x1 = start + (i + (f - 0.5f).coerceAtLeast(0f) * 2f) * gap
        val x2 = start + (i + (f * 2f).coerceAtMost(1f)) * gap
        p.color = 0xFFFFFFFF.toInt()
        r.set(x1 - dot * (if (pill) 1f else 1.3f), cy - dot, x2 + dot * (if (pill) 1f else 1.3f), cy + dot)
        c.drawRoundRect(r, dot, dot, p)
    }

    private fun pageAt(x: Float): Int {
        val start = width / 2f - gap * (count - 1) / 2f
        return ((x - start) / gap).roundToInt().coerceIn(0, count - 1)
    }

    private fun beginScrub() {
        if (scrubbing) return
        scrubbing = true
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (pill) { Motion.scale(this, 1.22f); glass.veilBoost = 1.8f }
    }

    private fun scrubTo(x: Float) {
        val pg = pageAt(x)
        if (pg != lastScrub) {
            if (lastScrub != -1) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            lastScrub = pg
            onScrub?.invoke(pg)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Invisible en la Biblioteca: ahí no debe tapar los toques a las apps de abajo.
        if (count <= 1 || (e.actionMasked == MotionEvent.ACTION_DOWN && alpha < 0.3f)) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; lastScrub = -1; scrubbing = false
                parent?.requestDisallowInterceptTouchEvent(true)
                postDelayed(longPress, 260)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scrubbing && abs(e.x - downX) > slop) { removeCallbacks(longPress); beginScrub() }
                if (scrubbing) scrubTo(e.x)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (!scrubbing && e.actionMasked == MotionEvent.ACTION_UP) {
                    // Toque: avanza o retrocede una página según el lado.
                    val cur = position.roundToInt().coerceIn(0, count - 1)
                    onScrub?.invoke((cur + if (e.x > width / 2f) 1 else -1).coerceIn(0, count - 1))
                }
                scrubbing = false
                Motion.scale(this, 1f)
                glass.veilBoost = 1f
            }
        }
        return true
    }
}
