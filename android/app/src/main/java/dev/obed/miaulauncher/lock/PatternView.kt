package dev.obed.miaulauncher.lock

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.obed.miaulauncher.dp
import kotlin.math.hypot
import kotlin.math.min

/** Rejilla de 3×3 puntos para dibujar un patrón. Entrega los puntos tocados como "0482…". */
@SuppressLint("ViewConstructor")
class PatternView(ctx: Context, private val onDone: (String) -> Unit) : View(ctx) {
    private val path = ArrayList<Int>()
    private var fx = 0f; private var fy = 0f
    private var error = false
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }
    private val on = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 5f.dp; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }

    private fun cell() = min(width, height) / 3f
    private fun cx(i: Int) = (width - cell() * 3) / 2f + cell() * (i % 3 + 0.5f)
    private fun cy(i: Int) = (height - cell() * 3) / 2f + cell() * (i / 3 + 0.5f)

    /** Marca el patrón como incorrecto (rojo) y lo borra al poco. */
    fun reject() {
        error = true; invalidate()
        postDelayed({ clear() }, 650)
    }

    fun clear() { path.clear(); error = false; invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        val s = MeasureSpec.getSize(w).coerceAtMost(300.dp)
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val col = if (error) 0xFFFF453A.toInt() else 0xFF0A84FF.toInt()
        on.color = col; line.color = col and 0x00FFFFFF or 0xB3000000.toInt()
        for (k in 1 until path.size) c.drawLine(cx(path[k - 1]), cy(path[k - 1]), cx(path[k]), cy(path[k]), line)
        if (path.isNotEmpty() && !error) c.drawLine(cx(path.last()), cy(path.last()), fx, fy, line)
        for (i in 0 until 9) {
            if (i in path) c.drawCircle(cx(i), cy(i), 11f.dp, on)
            c.drawCircle(cx(i), cy(i), 6f.dp, dot)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (error) return true
        fx = e.x; fy = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); path.clear(); hit() }
            MotionEvent.ACTION_MOVE -> hit()
            MotionEvent.ACTION_UP -> { if (path.isNotEmpty()) onDone(path.joinToString("")) ; fx = cx(path.lastOrNull() ?: 0); fy = cy(path.lastOrNull() ?: 0) }
            MotionEvent.ACTION_CANCEL -> clear()
        }
        invalidate()
        return true
    }

    private fun hit() {
        for (i in 0 until 9) {
            if (i in path || hypot(fx - cx(i), fy - cy(i)) > cell() * 0.32f) continue
            // Si salta un punto en línea recta (0→2), también cuenta el del medio, como en Android.
            path.lastOrNull()?.let { last -> val mid = midpoint(last, i); if (mid >= 0 && mid !in path) path += mid }
            path += i
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    companion object {
        /** Punto que queda en medio de [a] y [b] en línea recta (0→2 pasa por 1), o -1. */
        fun midpoint(a: Int, b: Int) = if ((a % 3 + b % 3) % 2 == 0 && (a / 3 + b / 3) % 2 == 0) (a + b) / 2 else -1
    }
}
