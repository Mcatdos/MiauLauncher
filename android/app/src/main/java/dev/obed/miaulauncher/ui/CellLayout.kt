package dev.obed.miaulauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.DragEvent
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import dev.obed.miaulauncher.R
import dev.obed.miaulauncher.dp

/** Lo que se está arrastrando. */
sealed class DragPayload {
    abstract val w: Int
    abstract val h: Int
    /** Clave de app, si lo arrastrado es una app. */
    abstract val key: String?
    data class FromHome(val page: Int, val x: Int, val y: Int, override val w: Int, override val h: Int, override val key: String?) : DragPayload()
    data class FromDock(val index: Int, override val key: String) : DragPayload() { override val w = 1; override val h = 1 }
    /** token = clave de app o "g:<id>" si es un grupo del cajón. */
    data class FromDrawer(val token: String, val tab: Long) : DragPayload() {
        override val w = 1; override val h = 1
        override val key get() = token.takeUnless { it.startsWith("g:") }
    }
    data class FromFolder(val folderId: Long, override val key: String) : DragPayload() { override val w = 1; override val h = 1 }
    data class FromGroup(val tab: Long, val groupId: Long, override val key: String) : DragPayload() { override val w = 1; override val h = 1 }
}

/**
 * Rejilla libre del escritorio (4×6 por defecto) y del dock. Cada hijo lleva su celda en [LP] y se
 * puede anclar en cualquier coordenada. Cuando un elemento cambia de sitio (soltar, reordenar,
 * cambiar de tamaño) se desliza a su nueva celda con el resorte estándar en lugar de saltar.
 */
class CellLayout(ctx: Context, var pageIndex: Int) : ViewGroup(ctx) {
    var cols = 4
    var rows = 6
    var accent = 0xFFFFFFFF.toInt()

    /** Toque largo en zona vacía (celda x, y). */
    var onEmptyLongPress: ((Int, Int) -> Unit)? = null
    var onEmptyTap: (() -> Unit)? = null
    var onDoubleTap: (() -> Unit)? = null
    /** Drop: (página, celda x, celda y, payload, ¿soltado sobre el centro de la celda?) */
    var onDrop: ((CellLayout, Int, Int, DragPayload, Boolean) -> Unit)? = null
    /** (celda x, celda y, x dentro del pager) mientras se arrastra encima. */
    var onDragHover: ((Int, Int, Float) -> Unit)? = null
    var onDragFinished: (() -> Unit)? = null
    var onDragExit: (() -> Unit)? = null

    class LP(var cx: Int, var cy: Int, var cw: Int = 1, var ch: Int = 1) : LayoutParams(MATCH_PARENT, MATCH_PARENT)

    private val hoverStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f.dp; color = 0x99FFFFFF.toInt() }
    private val hoverFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
    private var hover: RectF? = null
    /** Vista previa de tamaño mientras se arrastra el tirador. */
    private var sizeGhost: RectF? = null
    private val lastPos = HashMap<String, Rect>()

    val cellW get() = (width - paddingLeft - paddingRight) / cols.toFloat()
    val cellH get() = (height - paddingTop - paddingBottom) / rows.toFloat()

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onLongPress(e: MotionEvent) {
            val (x, y) = cellAt(e.x, e.y)
            onEmptyLongPress?.invoke(x, y)
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onEmptyTap?.invoke(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { if (!Jiggle.active) onDoubleTap?.invoke(); return true }
    })

    init {
        setWillNotDraw(false)
        setOnDragListener { _, e -> handleDrag(e) }
        clipChildren = false
        clipToPadding = false
    }

    fun put(v: View, x: Int, y: Int, w: Int = 1, h: Int = 1) {
        (v.parent as? ViewGroup)?.removeView(v)
        addView(v, LP(x, y, w, h))
    }

    fun cellAt(px: Float, py: Float): Pair<Int, Int> {
        val x = ((px - paddingLeft) / cellW).toInt().coerceIn(0, cols - 1)
        val y = ((py - paddingTop) / cellH).toInt().coerceIn(0, rows - 1)
        return x to y
    }

    fun childAt(x: Int, y: Int): View? = (0 until childCount).map(::getChildAt).firstOrNull {
        val lp = it.layoutParams as LP
        x >= lp.cx && x < lp.cx + lp.cw && y >= lp.cy && y < lp.cy + lp.ch
    }

    override fun onMeasure(w: Int, h: Int) {
        val ws = MeasureSpec.getSize(w); val hs = MeasureSpec.getSize(h)
        setMeasuredDimension(ws, hs)
        val cw = (ws - paddingLeft - paddingRight) / cols.toFloat()
        val ch = (hs - paddingTop - paddingBottom) / rows.toFloat()
        for (i in 0 until childCount) {
            val c = getChildAt(i); val lp = c.layoutParams as LP
            c.measure(
                MeasureSpec.makeMeasureSpec((cw * lp.cw).toInt(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((ch * lp.ch).toInt(), MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i); val lp = c.layoutParams as LP
            val x = (paddingLeft + lp.cx * cellW).toInt()
            val y = (paddingTop + lp.cy * cellH).toInt()
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
            val key = c.getTag(R.id.cell_key) as? String ?: continue
            val old = lastPos[key]
            if (old != null && (old.left != x || old.top != y) && width > 0) {
                // Se desliza desde donde estaba con el resorte estándar.
                c.translationX = (old.left - x).toFloat() + c.translationX
                c.translationY = (old.top - y).toFloat() + c.translationY
                Motion.translate(c, 0f, 0f)
            }
            lastPos[key] = Rect(x, y, x + c.measuredWidth, y + c.measuredHeight)
        }
    }

    /** Olvida la posición de un elemento (el que se suelta aparece con rebote, no deslizándose). */
    fun forget(key: String?) { if (key != null) lastPos.remove(key) }

    /** Guarda dónde se ve cada hijo ahora (incluido su desplazamiento), para continuar desde ahí tras recargar. */
    fun captureVisual() {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val key = c.getTag(R.id.cell_key) as? String ?: continue
            val l = (c.left + c.translationX).toInt(); val t = (c.top + c.translationY).toInt()
            lastPos[key] = Rect(l, t, l + c.width, t + c.height)
        }
    }

    /** Olvida posiciones de elementos que ya no existen. */
    fun pruneMemory() {
        val alive = (0 until childCount).mapNotNull { getChildAt(it).getTag(R.id.cell_key) as? String }.toSet()
        lastPos.keys.retainAll(alive)
    }

    override fun checkLayoutParams(p: LayoutParams?) = p is LP
    override fun generateLayoutParams(p: LayoutParams?): LayoutParams = LP(0, 0)
    override fun generateDefaultLayoutParams(): LayoutParams = LP(0, 0)

    override fun onTouchEvent(e: MotionEvent) = gestures.onTouchEvent(e)

    // ------------------------------------------------------------ tamaño con el tirador

    /** Celdas que ocuparía [v] si su esquina inferior derecha se arrastra (dx, dy). */
    fun spanFor(v: View, dx: Float, dy: Float, square: Boolean): Pair<Int, Int> {
        val lp = v.layoutParams as LP
        var w = Math.round((v.width + dx) / cellW).coerceIn(1, cols - lp.cx)
        var h = Math.round((v.height + dy) / cellH).coerceIn(1, rows - lp.cy)
        if (square) { val s = (if (w >= 2 || h >= 2) 2 else 1).coerceAtMost(minOf(cols - lp.cx, rows - lp.cy)); w = s; h = s }
        return w to h
    }

    fun showSizeGhost(v: View?, w: Int = 1, h: Int = 1) {
        sizeGhost = v?.let {
            val lp = it.layoutParams as LP
            RectF(paddingLeft + lp.cx * cellW, paddingTop + lp.cy * cellH, paddingLeft + (lp.cx + w) * cellW, paddingTop + (lp.cy + h) * cellH)
                .apply { inset(5f.dp, 5f.dp) }
        }
        invalidate()
    }

    // ------------------------------------------------------------ arrastrar y soltar

    private fun handleDrag(e: DragEvent): Boolean {
        val p = e.localState as? DragPayload ?: return false
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> return true
            DragEvent.ACTION_DRAG_LOCATION -> {
                val (x, y) = cellAt(e.x, e.y)
                val w = p.w.coerceAtMost(cols); val h = p.h.coerceAtMost(rows)
                val cx = x.coerceAtMost(cols - w); val cy = y.coerceAtMost(rows - h)
                hover = RectF(paddingLeft + cx * cellW, paddingTop + cy * cellH, paddingLeft + (cx + w) * cellW, paddingTop + (cy + h) * cellH)
                    .apply { inset(6f.dp, 6f.dp) }
                onDragHover?.invoke(x, y, e.x + left + translationX)
                invalidate()
            }
            DragEvent.ACTION_DRAG_EXITED -> { hover = null; invalidate(); onDragExit?.invoke() }
            DragEvent.ACTION_DROP -> {
                hover = null; invalidate()
                val (x, y) = cellAt(e.x, e.y)
                val fx = ((e.x - paddingLeft) / cellW) - x
                val fy = ((e.y - paddingTop) / cellH) - y
                val center = fx in 0.2f..0.8f && fy in 0.15f..0.75f
                val w = p.w.coerceAtMost(cols); val h = p.h.coerceAtMost(rows)
                onDrop?.invoke(this, x.coerceAtMost(cols - w), y.coerceAtMost(rows - h), p, center)
                return true
            }
            DragEvent.ACTION_DRAG_ENDED -> { hover = null; invalidate(); onDragFinished?.invoke() }
        }
        return true
    }

    override fun dispatchDraw(c: Canvas) {
        val r = 22f.dp
        hover?.let { c.drawRoundRect(it, r, r, hoverFill); c.drawRoundRect(it, r, r, hoverStroke) }
        sizeGhost?.let { c.drawRoundRect(it, r, r, hoverFill); c.drawRoundRect(it, r, r, hoverStroke) }
        super.dispatchDraw(c)
    }
}
