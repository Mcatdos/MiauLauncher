package dev.obed.miaulauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.obed.miaulauncher.AppV
import dev.obed.miaulauncher.dp

/**
 * Rejilla que coloca a sus hijos por orden y, cuando cambian de lugar, los desliza con el resorte
 * estándar (sustituye a LayoutTransition, que usa curvas con duración fija).
 */
class SpringGrid(ctx: Context) : ViewGroup(ctx) {
    var columns = 3; set(v) { field = v.coerceAtLeast(1); requestLayout() }
    var cellW = 92.dp
    var cellH = 104.dp
    private val last = HashMap<Any, Rect>()

    override fun onMeasure(w: Int, h: Int) {
        val rows = (childCount + columns - 1) / columns
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY))
        setMeasuredDimension(columns * cellW, rows.coerceAtLeast(1) * cellH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val x = (i % columns) * cellW; val y = (i / columns) * cellH
            c.layout(x, y, x + cellW, y + cellH)
            val key = c.tag ?: continue
            val old = last[key]
            if (old != null && (old.left != x || old.top != y)) {
                c.translationX += (old.left - x).toFloat(); c.translationY += (old.top - y).toFloat()
                Motion.translate(c, 0f, 0f)
            }
            last[key] = Rect(x, y, x + cellW, y + cellH)
        }
    }

    fun indexAt(x: Float, y: Float): Int {
        val col = (x / cellW).toInt().coerceIn(0, columns - 1)
        val row = (y / cellH).toInt().coerceAtLeast(0)
        return (row * columns + col).coerceIn(0, (childCount - 1).coerceAtLeast(0))
    }

    fun forget() = last.clear()
}

/**
 * Carpeta del escritorio, grupo o categoría de la Biblioteca: panel de cristal que crece desde su
 * ícono mientras el resto se desenfoca. Título grande y editable encima (como en iOS); dentro se
 * reordena arrastrando y, si sacas una app del panel, este se cierra para soltarla donde quieras.
 */
@SuppressLint("ViewConstructor")
class FolderPanel(ctx: Context, private val backdrop: Backdrop) : FrameLayout(ctx) {
    class Spec(
        val title: String,
        val color: Int?,
        val apps: List<AppV>,
        val makeIcon: (AppV) -> AppIconView,
        val payloadFor: (AppV) -> DragPayload,
        val onLaunch: (AppV, View) -> Unit,
        val onAppMenu: (View, AppV) -> Unit,
        val onStartDrag: (View, DragPayload) -> Unit,
        /** null = no se puede renombrar (categorías automáticas). */
        val onRename: ((String) -> Unit)?,
        val onColor: (() -> Unit)?,
        val onReorder: ((List<String>) -> Unit)?,
        val onClosed: () -> Unit,
        /** Al sacar una app del panel (por ejemplo, volver al escritorio desde la Biblioteca). */
        val onDragOut: (() -> Unit)? = null,
    )

    private val catcher = View(ctx)
    private val title = EditText(ctx).apply {
        setTextColor(Color.WHITE); textSize = 30f; background = null; gravity = Gravity.CENTER
        setSingleLine(); imeOptions = EditorInfo.IME_ACTION_DONE
        setShadowLayer(6f.dp, 0f, 1f.dp, 0x55000000)
    }
    private val colorBtn = ImageView(ctx).apply {
        setImageDrawable(Glyph(Glyph.Kind.PALETTE, 0xE6FFFFFF.toInt(), 0.08f))
        setPadding(8.dp, 8.dp, 8.dp, 8.dp)
    }
    private val panel = GlassFrame(ctx, Glass.Material.THIN, 36f.dp)
    private val grid = SpringGrid(ctx)
    private val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(grid) }
    private val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private var spec: Spec? = null
    private var anchor: RectF? = null
    private var draggingKey: String? = null
    var isOpen = false; private set

    private val progress = Motion.Value(0f) { p -> apply(p) }

    init {
        visibility = GONE
        addView(catcher, LayoutParams(-1, -1))
        header.addView(title, LinearLayout.LayoutParams(-2, -2))
        header.addView(colorBtn, LinearLayout.LayoutParams(38.dp, 38.dp))
        addView(header, LayoutParams(-1, -2))
        panel.setPadding(12.dp, 16.dp, 12.dp, 16.dp)
        panel.addView(scroll, LayoutParams(-2, -2, Gravity.CENTER))
        addView(panel, LayoutParams(-2, -2))
        catcher.setOnClickListener { close() }
        colorBtn.setOnClickListener { changed = true; spec?.onColor?.invoke() }
        title.setOnEditorActionListener { v, _, _ ->
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); v.clearFocus(); true
        }
        // Soltar fuera del panel: se cierra y deja seguir el arrastre hacia lo de abajo.
        catcher.setOnDragListener { _, e ->
            if (e.localState !is DragPayload) return@setOnDragListener false
            if (e.action == DragEvent.ACTION_DRAG_ENTERED) postDelayed(closeForDrag, 260)
            if (e.action == DragEvent.ACTION_DRAG_EXITED) removeCallbacks(closeForDrag)
            true
        }
        grid.setOnDragListener { _, e -> gridDrag(e) }
    }

    private val closeForDrag = Runnable {
        if (isOpen) { close(commitOrder = true); spec?.onDragOut?.invoke() }
    }

    fun open(s: Spec, from: View?, columns: Int, typeface: Typeface) {
        if (visibility == VISIBLE) closed() // reabrir a media animación de cierre: se termina la anterior
        spec = s
        anchor = from?.let { v ->
            val loc = IntArray(2).also { v.getLocationOnScreen(it) }
            val me = IntArray(2).also { getLocationOnScreen(it) }
            if (v is AppIconView) RectF(loc[0] - me[0] + v.iconRect.left.toFloat(), loc[1] - me[1] + v.iconRect.top.toFloat(),
                loc[0] - me[0] + v.iconRect.right.toFloat(), loc[1] - me[1] + v.iconRect.bottom.toFloat())
            else RectF(loc[0] - me[0].toFloat(), loc[1] - me[1].toFloat(), loc[0] - me[0] + v.width.toFloat(), loc[1] - me[1] + v.height.toFloat())
        }
        title.setText(s.title)
        title.typeface = Typeface.create(typeface, Typeface.BOLD)
        title.isEnabled = s.onRename != null
        colorBtn.visibility = if (s.onColor != null) VISIBLE else GONE
        if (Style.glassOn) {
            panel.setRadius(36f.dp)
            panel.glass.veilBoost = if (s.color != null) 1.4f else 1f
            panel.background = panel.glass
            s.color?.let { c -> panel.foreground = android.graphics.drawable.ColorDrawable((c and 0x00FFFFFF) or 0x33000000) } ?: run { panel.foreground = null }
        } else {
            // Clásico sin cristal: panel sólido como en la 0.2.
            val cfg = Style.cfg
            panel.setRadius(cfg.folderCorner.dp)
            panel.background = dev.obed.miaulauncher.rounded(s.color?.let { dev.obed.miaulauncher.withAlpha(it, 0.93f) } ?: cfg.folderBg, cfg.folderCorner)
            panel.foreground = null
        }

        val avail = (resources.displayMetrics.widthPixels - 56.dp - 24.dp)
        val cols = columns.coerceIn(3, 5)
        grid.columns = cols
        grid.cellW = avail / cols
        grid.cellH = (grid.cellW * 1.16f).toInt()
        grid.forget()
        grid.removeAllViews()
        s.apps.forEach { a -> grid.addView(cell(a)) }
        val maxH = (resources.displayMetrics.heightPixels * 0.56f).toInt()
        val rows = (s.apps.size + cols - 1) / cols
        (scroll.layoutParams as LayoutParams).height = minOf(rows.coerceAtLeast(1) * grid.cellH, maxH)

        visibility = VISIBLE
        isOpen = true
        apply(0f)
        post {
            layoutChildrenNow()
            progress.animateTo(1f)
            for (i in 0 until grid.childCount) (grid.getChildAt(i) as? AppIconView)?.popIn(40L + i * 14L)
        }
    }

    private fun layoutChildrenNow() {
        val w = width; val h = height
        panel.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        val pw = panel.measuredWidth; val ph = panel.measuredHeight
        (panel.layoutParams as LayoutParams).apply { leftMargin = (w - pw) / 2; topMargin = ((h - ph) / 2f + 20.dp).toInt() }
        (header.layoutParams as LayoutParams).apply { topMargin = ((h - ph) / 2f + 20.dp - 66.dp).toInt() }
        requestLayout()
    }

    private fun apply(p: Float) {
        backdrop.focus(p.coerceIn(0f, 1f))
        val a = anchor
        val q = p.coerceAtLeast(0f)
        header.alpha = q.coerceAtMost(1f)
        header.translationY = (1f - q) * 18.dp
        if (a == null || panel.width == 0) {
            panel.setReveal(null); panel.translationX = 0f; panel.translationY = 0f
            panel.alpha = q.coerceAtMost(1f); panel.scaleX = 0.8f + 0.2f * q; panel.scaleY = panel.scaleX
            return
        }
        // Crece desde el ícono de la carpeta: escala uniforme (los íconos no se deforman) y la forma
        // pasa del cuadro redondeado del ícono al panel completo con un recorte animado.
        val lp = panel.layoutParams as LayoutParams
        val pw = panel.width.toFloat(); val ph = panel.height.toFloat()
        val cx = lp.leftMargin + pw / 2f; val cy = lp.topMargin + ph / 2f
        val u0 = (a.width() / pw).coerceAtMost(1f)
        val u = u0 + (1f - u0) * p
        panel.scaleX = u; panel.scaleY = u
        panel.translationX = (a.centerX() - cx) * (1f - p); panel.translationY = (a.centerY() - cy) * (1f - p)
        val k = p.coerceIn(0f, 1f)
        if (k >= 1f) panel.setReveal(null) else {
            val w0 = a.width() / u0; val h0 = (a.height() / u0).coerceAtMost(ph)
            val rw = w0 + (pw - w0) * k; val rh = h0 + (ph - h0) * k
            revealRect.set((pw - rw) / 2f, (ph - rh) / 2f, (pw + rw) / 2f, (ph + rh) / 2f)
            panel.setReveal(revealRect, w0 * 0.225f + (panel.glass.radius - w0 * 0.225f) * k)
        }
        panel.alpha = (q * 3f).coerceAtMost(1f)
        scroll.alpha = ((q - 0.2f) / 0.6f).coerceIn(0f, 1f)
        scroll.scaleX = 0.92f + 0.08f * k; scroll.scaleY = scroll.scaleX
    }

    private val revealRect = RectF()

    private fun cell(a: AppV) = s().makeIcon(a).apply {
        tag = a.key
        setOnClickListener { v -> s().onLaunch(a, v); close() }
        setOnLongClickListener { v -> s().onAppMenu(v, a); true }
        onLiftDrag = { v ->
            draggingKey = a.key
            s().onStartDrag(v, s().payloadFor(a))
            v.alpha = 0.3f
        }
    }

    private fun s() = spec!!

    fun close(commitOrder: Boolean = false) {
        if (!isOpen) return
        isOpen = false
        val s = spec ?: return
        val name = title.text.toString().trim()
        if (s.onRename != null && name.isNotEmpty() && name != s.title) { changed = true; s.onRename.invoke(name) }
        if (commitOrder) commitOrder()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        title.clearFocus()
        progress.animateTo(0f, damping = Motion.DAMPING_NONE) { closed() }
        postDelayed(closeGuard, 900) // por si el resorte no llega a terminar (ventana oculta)
    }

    private val closeGuard = Runnable { closed() }
    /** Hubo cambios (nombre, color, orden): solo entonces hay que recargar el escritorio al cerrar. */
    private var changed = false

    private fun closed() {
        removeCallbacks(closeGuard); removeCallbacks(closeForDrag)
        progress.cancel()
        visibility = GONE
        backdrop.release()
        if (changed) { changed = false; spec?.onClosed?.invoke() }
    }

    /** Cierre inmediato (al arrastrar fuera, al salir del launcher). */
    fun closeNow() {
        isOpen = false
        closed()
    }

    private fun currentOrder() = (0 until grid.childCount).mapNotNull { grid.getChildAt(it).tag as? String }

    private fun commitOrder() {
        val s = spec ?: return
        val order = currentOrder()
        if (s.onReorder != null && order != s.apps.map { it.key }) { changed = true; s.onReorder.invoke(order) }
    }

    private fun gridDrag(e: DragEvent): Boolean {
        val p = e.localState as? DragPayload ?: return false
        val key = p.key ?: return false
        if (spec?.apps?.none { it.key == key } != false) return false
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> return true
            DragEvent.ACTION_DRAG_LOCATION -> {
                if (spec?.onReorder == null) return true
                val from = (0 until grid.childCount).firstOrNull { grid.getChildAt(it).tag == key } ?: return true
                val to = grid.indexAt(e.x, e.y)
                if (to != from) {
                    val v = grid.getChildAt(from)
                    grid.removeViewAt(from)
                    grid.addView(v, to)
                }
            }
            DragEvent.ACTION_DROP -> { commitOrder(); return true }
            DragEvent.ACTION_DRAG_ENDED -> {
                for (i in 0 until grid.childCount) Motion.fade(grid.getChildAt(i), 1f)
                draggingKey = null
            }
        }
        return true
    }
}
