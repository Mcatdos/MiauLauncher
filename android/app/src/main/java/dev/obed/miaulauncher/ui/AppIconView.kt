package dev.obed.miaulauncher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.obed.miaulauncher.dp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Ícono flotante: squircle continuo con el tema camaleón, sombra difusa debajo y nombre en
 * sans-serif Medium 11 sp con sombra sutil. Dibujado en Canvas, sin layouts anidados.
 * También sirve para carpetas (cristal con mini-rejilla 3×3) y accesos a archivos.
 *
 * Gestos: toque = abrir; mantener = menú Haptic Touch; mantener y arrastrar (o arrastrar en modo
 * edición) = levantar el ícono para moverlo.
 */
class AppIconView(ctx: Context) : View(ctx) {
    var icon: Drawable? = null; set(v) { field = v; invalidate() }
    /** Clave estable para la caché de bitmaps del tema (clave de app, o ruta de miniatura). */
    var iconKey: String = ""
    /** Carpeta: (clave, ícono) de sus primeras apps. */
    var folderIcons: List<Pair<String, Drawable>>? = null; set(v) { field = v; invalidate() }
    var folderTint: Int? = null
    var label: String = ""; set(v) { field = v; ellipsized = null; invalidate() }
    var showLabel = true; set(v) { field = v; requestLayout(); invalidate() }
    var iconScale = 1f; set(v) { field = v; requestLayout(); invalidate() }
    /** Tamaño fijo del ícono en px (biblioteca, menús); 0 = automático. */
    var fixedIconPx = 0
    var badgeCount = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var locked = false; set(v) { field = v; invalidate() }
    var fileBadge: String? = null; set(v) { field = v; invalidate() }
    /** Miniatura a sangre (fotos y videos) en vez de ícono. */
    var fullBleed = false
    var mergeHighlight = false; set(v) { if (field != v) { field = v; Motion.scale(this, if (v) 1.14f else 1f) } }

    // ---- modo edición
    var editMode = false; set(v) { if (field != v) { field = v; invalidate() } }
    var resizable = true
    var onRemove: ((AppIconView) -> Unit)? = null
    var onResize: ((phase: Int, dx: Float, dy: Float) -> Unit)? = null
    /** Arrastrar tras mantener presionado, o arrastrar en modo edición. */
    var onLiftDrag: ((AppIconView) -> Unit)? = null

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 11f.dp }
    private val badgeText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassBg = GlassDrawable(this, Glass.Material.ICON, squircle = true)
    private val lockGlyph = Glyph(Glyph.Kind.LOCK, Color.WHITE, 0.11f)
    val iconRect = Rect()
    private val anchor = RectF()
    private val m = Matrix()
    private var ellipsized: CharSequence? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    init { glassBg.callback = this }

    override fun verifyDrawable(who: Drawable) = who === glassBg || super.verifyDrawable(who)

    fun setLabelStyle(sizePx: Float, color: Int, shadow: Boolean) {
        textPaint.textSize = sizePx
        textPaint.color = color
        textPaint.typeface = Style.labelTypeface
        textPaint.letterSpacing = Style.cfg.labelSpacing
        if (shadow) textPaint.setShadowLayer(2.2f.dp, 0f, 0.6f.dp, 0x73000000) else textPaint.clearShadowLayer()
        ellipsized = null
        invalidate()
    }

    private fun labelSpace() = if (showLabel) textPaint.textSize * 1.75f else 0f

    fun iconSize(): Int {
        if (fixedIconPx > 0) return fixedIconPx
        val base = IconRenderer.baseSize * iconScale
        val avail = min(width * 0.86f, height - labelSpace() - 6.dp)
        // En celdas de 2×2 el ícono crece (íconos grandes de iOS 18).
        val big = width > 1.6f * 72.dp * iconScale && height > 1.6f * 72.dp
        val s = if (big) avail * 0.86f else min(base, avail)
        return s.toInt().coerceAtLeast(16.dp)
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = if (fixedIconPx > 0) fixedIconPx.toFloat() else IconRenderer.baseSize * iconScale
        val dw = (s + 18.dp).toInt()
        val dh = (s + labelSpace() + 16.dp).toInt()
        setMeasuredDimension(resolveSize(dw, w), resolveSize(dh, h))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { ellipsized = null }

    private fun layoutIcon() {
        val s = iconSize()
        val top = ((height - s - labelSpace()) / 2f).toInt().coerceAtLeast(if (fixedIconPx > 0) 0 else 4.dp)
        val left = (width - s) / 2
        iconRect.set(left, top, left + s, top + s)
        anchor.set(iconRect)
    }

    override fun onDraw(c: Canvas) {
        glassBg.used = false
        layoutIcon()
        val s = iconRect.width()
        val fi = folderIcons
        when {
            fi != null -> drawFolder(c, fi)
            fullBleed && icon is BitmapDrawable -> drawThumb(c, (icon as BitmapDrawable).bitmap)
            icon != null -> drawIcon(c, icon!!, iconKey)
            fileBadge != null -> drawFileBadge(c, fileBadge!!)
        }
        if (preview) return
        if (badgeCount > 0 && !editMode) drawBadge(c, s)
        if (locked) drawLock(c, s)
        if (showLabel && label.isNotEmpty()) {
            val text = ellipsized ?: TextUtils.ellipsize(label, textPaint, width - 4f.dp, TextUtils.TruncateAt.END).also { ellipsized = it }
            c.drawText(text, 0, text.length, width / 2f, iconRect.bottom + textPaint.textSize * 1.32f, textPaint)
        }
        val a = if (editMode) Jiggle.amplitude.coerceAtLeast(0.35f) else 0f
        if (editMode) {
            EditDecor.drawMinus(c, anchor, a)
            if (resizable && onResize != null) EditDecor.drawResize(c, anchor, a)
        }
    }

    /** Mientras el ícono se pinta en otro hilo (uno o dos cuadros): su silueta tenue. */
    private fun drawPlaceholder(c: Canvas, s: Int) {
        fill.color = 0x26FFFFFF
        c.save(); c.translate(iconRect.left.toFloat(), iconRect.top.toFloat())
        c.drawPath(IconRenderer.outline(s), fill); c.restore()
    }

    private fun drawShadow(c: Canvas, s: Int) {
        val pad = IconRenderer.shadowPad(s)
        c.drawBitmap(IconRenderer.shadow(s), (iconRect.left - pad).toFloat(), (iconRect.top - pad).toFloat(), paint)
    }

    private fun drawIcon(c: Canvas, d: Drawable, key: String) {
        val s = iconRect.width()
        if (IconRenderer.theme == IconRenderer.Theme.GLASS) {
            glassBg.setBounds(iconRect); glassBg.draw(c)
        } else if (!Style.classic || Style.cfg.iconShadow) drawShadow(c, s)
        val bmp = if (preview) IconRenderer.icon(key.ifEmpty { d.hashCode().toString() }, d, s)
        else IconRenderer.iconAsync(key.ifEmpty { d.hashCode().toString() }, d, s, this)
        if (bmp == null) { drawPlaceholder(c, s); return }
        c.drawBitmap(bmp, iconRect.left.toFloat(), iconRect.top.toFloat(), paint)
        if (Style.classic && Style.cfg.iconOutlineWidth > 0f) {
            outlinePaint.strokeWidth = Style.cfg.iconOutlineWidth.dp
            outlinePaint.color = Style.cfg.iconOutlineColor
            c.save(); c.translate(iconRect.left.toFloat(), iconRect.top.toFloat())
            c.drawPath(IconRenderer.outline(s), outlinePaint); c.restore()
        }
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun drawThumb(c: Canvas, b: Bitmap) {
        val s = iconRect.width().toFloat()
        drawShadow(c, iconRect.width())
        c.save()
        c.translate(iconRect.left.toFloat(), iconRect.top.toFloat())
        c.clipPath(IconRenderer.outline(iconRect.width()))
        val k = max(s / b.width, s / b.height)
        m.setScale(k, k); m.postTranslate((s - b.width * k) / 2f, (s - b.height * k) / 2f)
        c.drawBitmap(b, m, paint)
        c.restore()
    }

    private fun drawFolder(c: Canvas, icons: List<Pair<String, Drawable>>) {
        val size = iconRect.width()
        if (!Style.glassOn) {
            // Clásico sin cristal: fondo sólido con la forma de los íconos.
            fill.color = folderTint?.let { (it and 0x00FFFFFF) or 0x99000000.toInt() } ?: Style.cfg.folderBg
            c.save(); c.translate(iconRect.left.toFloat(), iconRect.top.toFloat())
            c.drawPath(IconRenderer.outline(size), fill); c.restore()
        } else {
            glassBg.setBounds(iconRect)
            glassBg.veilBoost = if (folderTint != null) 1.6f else 1f
            glassBg.draw(c)
        }
        if (Style.glassOn) folderTint?.let { t ->
            fill.color = (t and 0x00FFFFFF) or 0x40000000
            c.save(); c.translate(iconRect.left.toFloat(), iconRect.top.toFloat())
            c.drawPath(Squircle.path(size.toFloat(), size.toFloat()), fill); c.restore()
        }
        // iOS: rejilla 3×3 de mini íconos; clásico: 2×2.
        val n = if (Style.classic) 2 else 3
        val pad = size * (if (n == 2) 0.15f else 0.13f)
        val gap = size * (if (n == 2) 0.1f else 0.055f)
        val cell = ((size - pad * 2 - gap * (n - 1)) / n).toInt()
        icons.take(n * n).forEachIndexed { i, (k, d) ->
            val x = iconRect.left + pad + (i % n) * (cell + gap)
            val y = iconRect.top + pad + (i / n) * (cell + gap)
            IconRenderer.iconAsync(k, d, cell, this)?.let { b -> c.drawBitmap(b, x, y, paint) }
        }
    }

    private fun drawFileBadge(c: Canvas, ext: String) {
        val s = iconRect.width().toFloat()
        drawShadow(c, iconRect.width())
        c.save(); c.translate(iconRect.left.toFloat(), iconRect.top.toFloat())
        val dark = IconRenderer.theme == IconRenderer.Theme.DARK || IconRenderer.theme == IconRenderer.Theme.TINTED
        fill.color = if (dark) 0xFF1C1C1E.toInt() else Color.WHITE
        c.drawPath(IconRenderer.outline(iconRect.width()), fill)
        val folder = ext == "📁"
        val g = Glyph(if (folder) Glyph.Kind.FOLDER else Glyph.Kind.FILE, if (IconRenderer.theme == IconRenderer.Theme.TINTED) IconRenderer.tint else 0xFF0A84FF.toInt(), 0.07f)
        g.setBounds((s * 0.24f).toInt(), (s * 0.16f).toInt(), (s * 0.76f).toInt(), (s * 0.68f).toInt()); g.draw(c)
        if (!folder) {
            val p = TextPaint(textPaint).apply { clearShadowLayer(); color = if (dark) Color.WHITE else 0xFF3C3C43.toInt(); textSize = s * 0.15f; typeface = badgeText.typeface }
            c.drawText(ext.take(4).uppercase(), s / 2f, s * 0.86f, p)
        }
        c.restore()
    }

    private fun drawBadge(c: Canvas, s: Int) {
        val h = s * 0.36f
        badgeText.textSize = h * 0.62f
        val t = if (badgeCount > 99) "99+" else badgeCount.toString()
        val w = max(h, badgeText.measureText(t) + h * 0.6f)
        val cx = iconRect.right - h * 0.22f
        val cy = iconRect.top + h * 0.22f
        fill.color = if (Style.classic) Style.cfg.badgeColor else 0xFFFF3B30.toInt()
        fill.setShadowLayer(2f.dp, 0f, 1f.dp, 0x40000000)
        c.drawRoundRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, h / 2f, h / 2f, fill)
        fill.clearShadowLayer()
        c.drawText(t, cx, cy + badgeText.textSize * 0.36f, badgeText)
    }

    private fun drawLock(c: Canvas, s: Int) {
        val r = s * 0.17f
        val cx = iconRect.right - r * 0.55f
        val cy = iconRect.bottom - r * 0.55f
        fill.color = 0xB31C1C1E.toInt()
        c.drawCircle(cx, cy, r, fill)
        lockGlyph.setBounds((cx - r * 0.7f).toInt(), (cy - r * 0.7f).toInt(), (cx + r * 0.7f).toInt(), (cy + r * 0.7f).toInt())
        lockGlyph.draw(c)
    }

    /** Solo el ícono (sin nombre) para el menú Haptic Touch. */
    fun renderIcon(): Bitmap {
        layoutIcon()
        val s = iconRect.width()
        val pad = IconRenderer.shadowPad(s)
        val b = Bitmap.createBitmap(s + pad * 2, s + pad * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.translate((pad - iconRect.left).toFloat(), (pad - iconRect.top).toFloat())
        preview = true
        onDraw(c)
        preview = false
        return b
    }

    private var preview = false

    // ------------------------------------------------------------ toques

    private var downX = 0f
    private var downY = 0f
    private var longFired = false
    private var lifted = false
    private var resizing = false

    override fun performLongClick(): Boolean {
        if (editMode) return true
        longFired = true
        parent?.requestDisallowInterceptTouchEvent(true)
        return super.performLongClick()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; longFired = false; lifted = false; resizing = false
                if (editMode) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (EditDecor.hitsMinus(anchor, e.x, e.y)) { onRemove?.invoke(this); return true }
                    if (resizable && onResize != null && EditDecor.hitsResize(anchor, e.x, e.y)) {
                        resizing = true; onResize?.invoke(0, 0f, 0f); return true
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (resizing) { onResize?.invoke(1, e.x - downX, e.y - downY); return true }
                val d = hypot(e.x - downX, e.y - downY)
                if (!lifted && ((longFired && d > 10.dp) || (editMode && d > slop))) {
                    lifted = true
                    cancelLongPress()
                    isPressed = false
                    onLiftDrag?.invoke(this)
                    return true
                }
                if (lifted) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (resizing) { resizing = false; onResize?.invoke(if (e.actionMasked == MotionEvent.ACTION_UP) 2 else 3, e.x - downX, e.y - downY); return true }
                if (lifted) { lifted = false; return true }
            }
        }
        return super.onTouchEvent(e)
    }

    /** Respuesta al toque: se hunde rápido y vuelve con un rebote suave. */
    override fun setPressed(pressed: Boolean) {
        if (pressed == isPressed) return
        super.setPressed(pressed)
        if (mergeHighlight) return
        Motion.scale(this, if (pressed) 0.9f else 1f, if (pressed) Motion.STIFFNESS_TOUCH else Motion.STIFFNESS)
    }

    /** Aparición con resorte (al soltar un ícono o al abrir una carpeta). */
    fun popIn(delay: Long = 0) {
        scaleX = 0.6f; scaleY = 0.6f; alpha = 0f
        postDelayed({ Motion.scale(this, 1f); Motion.fade(this, 1f) }, delay)
    }
}
