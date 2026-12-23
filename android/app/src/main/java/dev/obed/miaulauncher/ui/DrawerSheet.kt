package dev.obed.miaulauncher.ui

import android.content.Context
import android.graphics.Outline
import android.graphics.PointF
import android.graphics.drawable.GradientDrawable
import android.view.Choreographer
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import dev.obed.miaulauncher.Core
import dev.obed.miaulauncher.dp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Contenedor del cajón cuando se abre por encima del escritorio (abajo, arriba, izquierda o derecha).
 * Sigue al dedo con un resorte en Rust y aplica el estilo de apertura (deslizar, zoom, círculo,
 * desvanecer o rebote). Se cierra con el gesto contrario cuando la lista ya no puede desplazarse.
 */
class DrawerSheet(ctx: Context, private val drawer: DrawerPage) : FrameLayout(ctx) {
    interface Listener {
        fun onSheetProgress(p: Float, t: FloatArray)
        fun onSheetSettled(open: Boolean)
    }

    var listener: Listener? = null
    var dir = 0 // 0 abajo, 1 arriba, 2 izquierda, 3 derecha
    var style = 0
    var cornerDp = 28f
    var revealOrigin: PointF? = null

    private val t = FloatArray(Core.SHEET_STRIDE)
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val maxFling = ViewConfiguration.get(ctx).scaledMaximumFlingVelocity.toFloat()
    private var running = false
    private var dragging = false
    private var lastFrame = 0L
    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var last = 0f
    private var closing = false
    private var wasOpen = false
    private var revealRadius = 0f

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            val dt = if (lastFrame == 0L) 1f / 60f else (now - lastFrame) / 1e9f
            lastFrame = now
            val moving = Core.sheetStep(dt)
            apply()
            if (moving) Choreographer.getInstance().postFrameCallback(this)
            else {
                running = false; lastFrame = 0L
                drawer.setLayerType(LAYER_TYPE_NONE, null)
                val open = Core.sheetIsOpen()
                if (!open) visibility = GONE
                if (open != wasOpen) { wasOpen = open; listener?.onSheetSettled(open) }
            }
        }
    }

    /** Pone el cajón dentro de este contenedor (modo superpuesto). */
    fun adopt() {
        if (drawer.parent !== this) {
            (drawer.parent as? android.view.ViewGroup)?.removeView(drawer)
            addView(drawer, LayoutParams(-1, -1))
        }
        drawer.inSheet = true
        drawer.clipToOutline = true
    }

    init {
        visibility = GONE
        drawer.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                if (style == 2) {
                    val c = revealOrigin ?: PointF(v.width / 2f, v.height.toFloat())
                    val r = revealRadius
                    o.setOval((c.x - r).toInt(), (c.y - r).toInt(), (c.x + r).toInt(), (c.y + r).toInt())
                } else o.setRoundRect(0, 0, v.width, v.height, cornerDp.dp)
            }
        }
    }

    val isOpen get() = Core.sheetIsOpen()
    val isShowing get() = visibility == VISIBLE

    fun configure(dir: Int, style: Int, corner: Float, stiffness: Float, damping: Float, bg: Int) {
        this.dir = dir; this.style = style; cornerDp = corner
        Core.sheetConfigure(stiffness, if (style == 4) (damping * 0.62f).coerceAtLeast(0.4f) else damping)
        val r = corner.dp
        val radii = when (dir) {
            1 -> floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            2 -> floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            3 -> floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            else -> floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        drawer.background = if (Style.glassOn) drawer.glass.apply { radius = r; border = true }
        else GradientDrawable().apply { setColor(bg); cornerRadii = radii }
        drawer.invalidateOutline()
    }

    private fun axisSize() = if (dir < 2) height.toFloat().coerceAtLeast(1f) else width.toFloat().coerceAtLeast(1f)

    /** Convierte un movimiento en px a "fracción de apertura" según la dirección. */
    private fun toOpen(deltaPx: Float) = when (dir) { 0 -> -deltaPx; 1 -> deltaPx; 2 -> deltaPx; else -> -deltaPx } / axisSize()

    fun open(animate: Boolean = true, origin: PointF? = null) {
        revealOrigin = origin
        visibility = VISIBLE
        Core.sheetSnap(true, animate)
        if (animate) start() else { apply(); wasOpen = true; listener?.onSheetSettled(true) }
    }

    fun close(animate: Boolean = true) {
        if (!isShowing) return
        Core.sheetSnap(false, animate)
        if (animate) start() else { apply(); visibility = GONE; wasOpen = false; listener?.onSheetSettled(false) }
    }

    // ---- Apertura arrastrando desde el escritorio (la llama el pager) ----
    fun beginDrag() {
        visibility = VISIBLE
        revealOrigin = null
        Core.sheetDragBegin()
        dragging = true
        start()
    }
    fun dragBy(deltaPx: Float) = Core.sheetDragBy(toOpen(deltaPx))
    fun release(velocityPx: Float) {
        dragging = false
        Core.sheetRelease(toOpen(velocityPx))
        start()
    }

    private fun start() {
        if (running) return
        running = true; lastFrame = 0L
        drawer.setLayerType(LAYER_TYPE_HARDWARE, null)
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun apply() {
        if (width == 0) { post { apply() }; return }
        Core.sheetTransform(style, dir, width.toFloat(), height.toFloat(), t)
        drawer.translationX = t[0]; drawer.translationY = t[1]
        drawer.pivotX = when (dir) { 2 -> 0f; 3 -> width.toFloat(); else -> width / 2f }
        drawer.pivotY = when (dir) { 0 -> height.toFloat(); 1 -> 0f; else -> height / 2f }
        drawer.scaleX = t[2]; drawer.scaleY = t[2]
        drawer.alpha = t[3]
        if (t[4] >= 0f) {
            val c = revealOrigin ?: PointF(width / 2f, height.toFloat())
            val far = max(max(hypot(c.x, c.y), hypot(width - c.x, c.y)), max(hypot(c.x, height - c.y), hypot(width - c.x, height - c.y)))
            revealRadius = t[4] * far
            drawer.invalidateOutline()
        }
        listener?.onSheetProgress(Core.sheetPosition(), t)
    }

    // ---- Cierre con gesto ----
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; closing = false
                tracker?.recycle(); tracker = VelocityTracker.obtain(); tracker?.addMovement(e)
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(e)
                return checkClose(e)
            }
        }
        return false
    }

    private fun checkClose(e: MotionEvent): Boolean {
        if (closing) return true
        val dx = e.x - downX; val dy = e.y - downY
        val wants = when (dir) {
            0 -> dy > slop && abs(dy) > abs(dx) * 1.3f && drawer.atTop(downY)
            1 -> dy < -slop && abs(dy) > abs(dx) * 1.3f && drawer.atBottom()
            2 -> dx < -slop && abs(dx) > abs(dy) * 1.3f
            else -> dx > slop && abs(dx) > abs(dy) * 1.3f
        }
        if (wants) {
            closing = true
            last = if (dir < 2) e.y else e.x
            Core.sheetDragBegin(); dragging = true; start()
        }
        return wants
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x; downY = e.y; closing = false
            tracker?.recycle(); tracker = VelocityTracker.obtain()
        }
        tracker?.addMovement(e)
        if (!closing && e.actionMasked == MotionEvent.ACTION_MOVE) checkClose(e)
        if (!closing) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val v = if (dir < 2) e.y else e.x
                dragBy(v - last); last = v
            }
            MotionEvent.ACTION_POINTER_UP -> if (e.actionIndex == 0) last = if (dir < 2) e.getY(1) else e.getX(1)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finishClose()
        }
        return true
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        val r = super.dispatchTouchEvent(e)
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && closing) finishClose()
        return r
    }

    private fun finishClose() {
        if (!closing) return
        closing = false
        tracker?.computeCurrentVelocity(1000, maxFling)
        val v = if (dir < 2) tracker?.yVelocity ?: 0f else tracker?.xVelocity ?: 0f
        release(v)
        tracker?.recycle(); tracker = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Choreographer.getInstance().removeFrameCallback(frame)
        running = false
        if (dragging) { dragging = false; Core.sheetRelease(0f) }
    }
}
