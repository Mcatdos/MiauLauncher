package dev.obed.miaulauncher.ui

import android.app.WallpaperManager
import android.content.Context
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import dev.obed.miaulauncher.Core
import kotlin.math.abs

/** Gestos que el pager entrega al cajón superpuesto (abrirlo siguiendo el dedo). */
interface SheetGesture {
    /** ¿Empieza a abrir el cajón? vertical = gesto vertical; sign = signo del movimiento (+ abajo/derecha). */
    fun start(vertical: Boolean, sign: Int): Boolean
    fun move(deltaPx: Float)
    fun end(velocityPx: Float)
}

/**
 * Tira continua de páginas. Física (resorte, lanzamiento, bordes elásticos, scroll circular) y efecto
 * de transición viven en Rust; aquí se reenvía el dedo y se aplican transformaciones de GPU.
 *
 * Corrección v2 del "cajón atascado": nunca se roba el toque en ACTION_DOWN, y [dispatchTouchEvent]
 * garantiza que cualquier arrastre iniciado en Rust se suelte al levantar el dedo pase lo que pase.
 */
class ContinuousPager(ctx: Context) : ViewGroup(ctx) {
    var onPageSettled: ((Int) -> Unit)? = null
    var onScroll: ((Float) -> Unit)? = null
    var onVerticalFling: ((Int) -> Unit)? = null
    var sheetGesture: SheetGesture? = null
    /** Página donde el gesto vertical se deja a la vista hija (el cajón cuando es página). */
    var verticalBlockedPage = -1
    /** -1: el cajón sale por la izquierda al deslizar desde la primera página; 1: por la derecha desde la última. */
    var edgeSheet = 0
    var haptics = true

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val maxFling = ViewConfiguration.get(ctx).scaledMaximumFlingVelocity.toFloat()
    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var mode = 0 // 0 nada, 1 páginas, 2 vertical (acción), 3 cajón superpuesto
    private var sheetVertical = true
    private var dragActive = false // Rust está en modo arrastre
    private var buf = FloatArray(0)
    private var lastFrame = 0L
    private var running = false
    private var lastSettled = -1
    private val wallpaper = WallpaperManager.getInstance(ctx)
    private var offsetsSet = false

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            val dt = if (lastFrame == 0L) 1f / 60f else (now - lastFrame) / 1e9f
            lastFrame = now
            val moving = Core.pagerStep(dt)
            apply()
            if (moving && (dragActive || running)) Choreographer.getInstance().postFrameCallback(this)
            else stopFrames(settled = true)
        }
    }

    private var configured: List<Any>? = null

    /** Devuelve false si nada cambió: así una recarga no corta el deslizamiento que esté en curso. */
    fun configure(count: Int, wrap: Boolean, effect: Int, stiffness: Float, damping: Float): Boolean {
        val camera = 8000 * resources.displayMetrics.density
        for (i in 0 until childCount) getChildAt(i).cameraDistance = camera
        val key = listOf(count, wrap, effect, stiffness, damping)
        if (key == configured) return false
        configured = key
        Core.pagerConfigure(count, wrap, effect, stiffness, damping)
        if (buf.size < count * Core.STRIDE) buf = FloatArray(count * Core.STRIDE)
        post { apply() }
        return true
    }

    val currentPage: Int get() = Core.pagerCurrentPage()

    fun snapTo(page: Int, animate: Boolean = true) {
        endDrag(0f, apply = false)
        Core.pagerSnapTo(page, animate)
        if (animate) start() else { apply(); settled(page) }
    }

    private fun start() {
        if (running) return
        running = true
        lastFrame = 0L
        setLayers(true)
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun stopFrames(settled: Boolean) {
        running = false
        lastFrame = 0L
        setLayers(false)
        if (settled) settled(Core.pagerCurrentPage())
    }

    private fun settled(p: Int) {
        if (p != lastSettled && lastSettled != -1 && haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        lastSettled = p
        onPageSettled?.invoke(p)
    }

    private fun setLayers(on: Boolean) {
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val t = if (on) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE
            if (v.layerType != t) v.setLayerType(t, null)
        }
    }

    fun apply() {
        if (width == 0 || childCount == 0) return
        if (buf.size < childCount * Core.STRIDE) buf = FloatArray(childCount * Core.STRIDE)
        Core.pagerTransforms(width.toFloat(), height.toFloat(), buf)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val b = i * Core.STRIDE
            if (buf[b + 8] < 0.5f) {
                if (v.visibility != INVISIBLE) v.visibility = INVISIBLE
                v.translationX = width * 4f
                continue
            }
            if (v.visibility != VISIBLE) v.visibility = VISIBLE
            v.pivotX = buf[b + 6]; v.pivotY = buf[b + 7]
            v.translationX = buf[b]; v.translationY = buf[b + 1]
            v.scaleX = buf[b + 2]; v.scaleY = buf[b + 2]
            v.alpha = buf[b + 3]
            v.rotationY = buf[b + 4]; v.rotation = buf[b + 5]
            v.translationZ = 1f - abs(buf[b] / width.toFloat()).coerceAtMost(1f)
        }
        val pos = Core.pagerPosition()
        onScroll?.invoke(pos)
        // Fondo fijo y centrado (como iOS): así el cristal, que muestrea el fondo, siempre coincide con él.
        if (windowToken != null && !offsetsSet) {
            offsetsSet = runCatching { wallpaper.setWallpaperOffsets(windowToken, 0.5f, 0.5f) }.isSuccess
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        val ws = MeasureSpec.getSize(w); val hs = MeasureSpec.getSize(h)
        setMeasuredDimension(ws, hs)
        val cw = MeasureSpec.makeMeasureSpec(ws, MeasureSpec.EXACTLY)
        val ch = MeasureSpec.makeMeasureSpec(hs, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(cw, ch)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).layout(0, 0, r - l, b - t)
        apply()
    }

    // ------------------------------------------------------------ toques

    /** Siempre ve todos los eventos del gesto: aquí se garantiza que nada quede "atascado". */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; mode = 0
            tracker?.recycle(); tracker = VelocityTracker.obtain()
        }
        tracker?.addMovement(e)
        val handled = super.dispatchTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (dragActive) endDrag(velocityX(), apply = true) // red de seguridad
            mode = 0
            tracker?.recycle(); tracker = null
        }
        return handled
    }

    private fun velocityX(): Float {
        tracker?.computeCurrentVelocity(1000, maxFling)
        return tracker?.xVelocity ?: 0f
    }

    private fun velocityY(): Float {
        tracker?.computeCurrentVelocity(1000, maxFling)
        return tracker?.yVelocity ?: 0f
    }

    /** Decide el modo según el movimiento. Devuelve true si el pager toma el gesto. */
    private fun classify(e: MotionEvent): Boolean {
        if (mode != 0) return true
        val dx = e.x - downX; val dy = e.y - downY
        if (abs(dx) > slop && abs(dx) > abs(dy) * 1.2f) {
            val sign = if (dx > 0) 1 else -1
            val atFirst = currentPage == 0 && Core.pagerPosition() < 0.05f
            val atLast = currentPage == childCount - 1 && Core.pagerPosition() > childCount - 1.05f
            if ((edgeSheet == -1 && atFirst && sign > 0) || (edgeSheet == 1 && atLast && sign < 0)) {
                if (sheetGesture?.start(false, sign) == true) { mode = 3; sheetVertical = false; lastX = e.x; return true }
            }
            mode = 1; lastX = e.x
            beginDrag()
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        if (abs(dy) > slop * 2 && abs(dy) > abs(dx) * 1.5f && currentPage != verticalBlockedPage) {
            val sign = if (dy > 0) 1 else -1
            mode = if (sheetGesture?.start(true, sign) == true) 3 else 2
            sheetVertical = true; lastY = e.y
            return true
        }
        return false
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean =
        e.actionMasked == MotionEvent.ACTION_MOVE && classify(e)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (mode == 0) classify(e)
                when (mode) {
                    1 -> {
                        val dx = e.x - lastX; lastX = e.x
                        Core.pagerDragBy(-dx / width)
                        if (!running) apply()
                    }
                    3 -> if (sheetVertical) { sheetGesture?.move(e.y - lastY); lastY = e.y } else { sheetGesture?.move(e.x - lastX); lastX = e.x }
                }
            }
            // Se levantó el primer dedo y queda otro: se sigue desde el que queda, sin saltar de página.
            MotionEvent.ACTION_POINTER_UP -> if (e.actionIndex == 0) { lastX = e.getX(1); lastY = e.getY(1) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (mode) {
                    1 -> endDrag(velocityX(), apply = true)
                    2 -> if (e.actionMasked == MotionEvent.ACTION_UP) onVerticalFling?.invoke(if (e.y - downY > 0) 1 else -1)
                    3 -> sheetGesture?.end(if (sheetVertical) velocityY() else velocityX())
                }
                mode = 0
            }
        }
        return true
    }

    private fun beginDrag() {
        Core.pagerDragBegin()
        dragActive = true
        start()
    }

    private fun endDrag(vx: Float, apply: Boolean) {
        if (!dragActive) return
        dragActive = false
        Core.pagerRelease(if (width > 0) -vx / width else 0f)
        if (apply) start() // si el bucle de frames ya corre, sigue; si no, arranca
    }

    // ---- Cambio de página mientras se arrastra un ícono hacia el borde ----
    private var edgeDir = 0
    private val edgeRunnable: Runnable = object : Runnable {
        override fun run() {
            if (edgeDir != 0) {
                snapTo(Math.floorMod(currentPage + edgeDir, childCount))
                postDelayed(this, 900)
            }
        }
    }

    fun dragHover(xInPager: Float) {
        val edge = width * 0.07f
        val dir = when { xInPager < edge -> -1; xInPager > width - edge -> 1; else -> 0 }
        if (dir != edgeDir) {
            edgeDir = dir
            removeCallbacks(edgeRunnable)
            if (dir != 0) postDelayed(edgeRunnable, 450)
        }
    }

    fun dragEnded() {
        edgeDir = 0
        removeCallbacks(edgeRunnable)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Choreographer.getInstance().removeFrameCallback(frame)
        running = false
        offsetsSet = false
        if (dragActive) { dragActive = false; Core.pagerRelease(0f) }
    }
}
