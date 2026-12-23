package dev.obed.miaulauncher.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import dev.obed.miaulauncher.Cfg
import dev.obed.miaulauncher.dp

/**
 * Tintado camaleón: convierte cualquier ícono (adaptativo o antiguo) en un squircle continuo con el tema elegido.
 *  - light : ícono original a sangre dentro del squircle.
 *  - dark  : fondo gris carbón #1C1C1E con el dibujo del ícono encima.
 *  - glass : glifo monocromático translúcido (el fondo de cristal lo pone [AppIconView] en vivo).
 *  - tinted: glifo con la matriz de color del tono elegido sobre un fondo oscuro teñido.
 * Los resultados se guardan como bitmaps listos para dibujar (cero trabajo por frame).
 */
object IconRenderer {
    enum class Theme { LIGHT, DARK, GLASS, TINTED }

    var theme = Theme.LIGHT; private set
    var tint = 0xFF6FA8FF.toInt(); private set
    private var stamp = ""

    private val cache = object : LruCache<String, Bitmap>(28 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val shadows = HashMap<Int, Bitmap>()
    private val warm = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "miau-icons").apply { priority = Thread.MIN_PRIORITY + 1 } }

    private val demand = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "miau-icons-now") }
    private val waiting = HashMap<String, ArrayList<java.lang.ref.WeakReference<android.view.View>>>()
    /** Sube cada vez que cambia el tema o la forma: los trabajos viejos ya no ensucian la caché. */
    @Volatile private var gen = 0

    /**
     * Versión sin bloqueo: si el ícono ya está pintado lo devuelve; si no, lo pinta en otro hilo y vuelve a
     * dibujar [target] cuando está listo (mientras tanto el ícono no frena al hilo de la interfaz).
     */
    fun iconAsync(key: String, d: Drawable, size: Int, target: android.view.View): Bitmap? {
        val th = theme
        val k = "$key|$size|$th|$gen"
        cache.get(k)?.let { return it }
        val ref = java.lang.ref.WeakReference(target)
        synchronized(waiting) {
            cache.get(k)?.let { return it }
            val list = waiting[k]
            if (list != null) { list += ref; return null }
            waiting[k] = arrayListOf(ref)
        }
        val copy = d.constantState?.newDrawable()?.mutate()
        if (copy == null) { synchronized(waiting) { waiting.remove(k) }; return icon(key, d, size) }
        demand.execute {
            val bmp = runCatching { render(copy, size, th) }.onFailure { android.util.Log.w("MiauIcons", "no se pudo pintar $key", it) }.getOrNull()
                // Ícono dañado: se guarda uno vacío. Avisar sin guardar nada lo volvería a pedir en cada cuadro, sin fin.
                ?: runCatching { Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888) }.getOrNull()
            // Guardar y avisar dentro del mismo candado: nadie puede quedarse esperando sin aviso.
            val targets = synchronized(waiting) {
                if (bmp != null) cache.put(k, bmp)
                waiting.remove(k)
            }
            if (bmp != null) targets?.forEach { it.get()?.postInvalidate() }
        }
        return null
    }

    /**
     * Pinta por adelantado, en un hilo aparte, los íconos que van a verse (copias independientes de cada
     * Drawable): al dibujar el escritorio ya están listos y no hay tirones.
     */
    fun prewarm(items: List<Pair<String, Drawable>>, size: Int) {
        if (size <= 0) return
        val th = theme
        val g = gen
        warm.execute {
            for ((key, d) in items) {
                if (g != gen) return@execute
                val k = "$key|$size|$th|$g"
                if (cache.get(k) != null) continue
                val copy = d.constantState?.newDrawable()?.mutate() ?: continue
                runCatching { cache.put(k, render(copy, size, th)) }
            }
        }
    }

    fun themeOf(name: String) = when (name) {
        "dark" -> Theme.DARK
        "glass" -> Theme.GLASS
        "tinted" -> Theme.TINTED
        else -> Theme.LIGHT
    }

    fun update(cfg: Cfg) {
        val t = themeOf(cfg.iconTheme)
        val c = cfg.iconTint
        val s = "$t|$c|${cfg.iconInnerScale}|${cfg.iconBgColor}|${cfg.uiStyle}|${cfg.iconShape}|${cfg.shapeRadii.joinToString()}|${cfg.shapeExponent}|${cfg.iconForceShape}"
        if (s != stamp) { stamp = s; gen++; cache.evictAll(); synchronized(shadows) { shadows.clear() } }
        theme = t; tint = c
        Glass.dark = t == Theme.DARK || t == Theme.TINTED
        Glass.intensity = cfg.glassIntensity
    }

    fun forget(prefix: String) {
        cache.snapshot().keys.filter { it.startsWith(prefix) }.forEach { cache.remove(it) }
    }

    /**
     * Bitmap del ícono para [key] a [size] px con el tema actual. En el tema cristal el bitmap
     * es solo el glifo (transparente alrededor) y el fondo se dibuja aparte.
     */
    fun icon(key: String, d: Drawable, size: Int, themeOverride: Theme? = null): Bitmap {
        val th = themeOverride ?: theme
        val k = "$key|$size|$th|$gen"
        cache.get(k)?.let { return it }
        val b = render(d, size, th)
        cache.put(k, b)
        return b
    }

    /** Forma del ícono: squircle en iOS; en clásico la forma elegida (o la del sistema). null = sin máscara. */
    private fun maskFor(d: Drawable, size: Int): android.graphics.Path? {
        val s = size.toFloat()
        if (!Style.classic) return Squircle.path(s, s)
        if (Style.shapeOn) return if (d is AdaptiveIconDrawable || Style.cfg.iconForceShape) Style.shapePath(size) else null
        if (d is AdaptiveIconDrawable) { d.setBounds(0, 0, size, size); return android.graphics.Path(d.iconMask) }
        return null
    }

    /** Silueta para la sombra y el contorno (la misma forma que el ícono). */
    fun outline(size: Int): android.graphics.Path =
        if (Style.classic && Style.shapeOn) Style.shapePath(size) else Squircle.path(size.toFloat(), size.toFloat())

    private fun render(d: Drawable, size: Int, th: Theme): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val s = size.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val tmp = Rect()
        val inner = Style.cfg.iconInnerScale
        val mask = maskFor(d, size)
        if (mask == null) {
            // Ícono tal cual (forma del sistema con íconos antiguos): solo se le aplica el color del tema.
            val f = when (th) { Theme.LIGHT -> null; Theme.DARK -> darkLegacy; Theme.GLASS -> legacyGlass; Theme.TINTED -> tintMatrix(tint) }
            drawLegacy(c, d, size, 1f, f)
            return out
        }
        when (th) {
            Theme.LIGHT -> {
                c.save(); c.clipPath(mask)
                if (d is AdaptiveIconDrawable) drawLayers(c, d, size, inner, bg = true, fg = true, tmp = tmp)
                else {
                    paint.color = Style.cfg.iconBgColor
                    c.drawRect(0f, 0f, s, s, paint)
                    drawLegacy(c, d, size, 0.78f * inner, null)
                }
                c.restore()
            }
            Theme.DARK -> {
                c.save(); c.clipPath(mask)
                paint.shader = LinearGradient(0f, 0f, 0f, s, 0xFF2C2C2E.toInt(), 0xFF1C1C1E.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, s, s, paint)
                paint.shader = null
                if (d is AdaptiveIconDrawable) drawLayers(c, d, size, inner, bg = false, fg = true, filter = darkBoost, tmp = tmp)
                else drawLegacy(c, d, size, 0.74f * inner, darkLegacy)
                c.restore()
            }
            Theme.GLASS -> {
                c.save(); c.clipPath(mask)
                drawGlyph(c, d, size, inner, whiteGlyph, legacyGlass, tmp)
                c.restore()
            }
            Theme.TINTED -> {
                c.save(); c.clipPath(mask)
                val base = blend(0xFF0E0E10.toInt(), tint, 0.16f)
                val top = blend(0xFF1A1A1E.toInt(), tint, 0.30f)
                paint.shader = LinearGradient(0f, 0f, 0f, s, top, base, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, s, s, paint)
                paint.shader = null
                drawGlyph(c, d, size, inner, tintMatrix(tint), tintMatrix(tint), tmp)
                c.restore()
            }
        }
        return out
    }

    /** Capas de 108 dp con 72 dp visibles: se dibujan a 1.5× para que la forma quede a sangre. */
    private fun drawLayers(c: Canvas, d: AdaptiveIconDrawable, size: Int, inner: Float, bg: Boolean, fg: Boolean, filter: android.graphics.ColorFilter? = null, tmp: Rect) {
        val big = (size * 1.5f * inner).toInt()
        val o = (size - big) / 2
        tmp.set(o, o, o + big, o + big)
        if (bg) d.background?.let { it.bounds = tmp; it.colorFilter = null; it.draw(c) }
        if (fg) d.foreground?.let { it.bounds = tmp; it.colorFilter = filter; it.draw(c); it.colorFilter = null }
    }

    private fun drawLegacy(c: Canvas, d: Drawable, size: Int, frac: Float, filter: android.graphics.ColorFilter?) {
        val inner = (size * frac).toInt()
        val o = (size - inner) / 2
        val old = Rect(d.bounds)
        d.setBounds(o, o, o + inner, o + inner)
        d.colorFilter = filter
        d.draw(c)
        d.colorFilter = null
        d.bounds = old
    }

    /** Glifo monocromático: capa monochrome (Android 13+), si no la silueta del primer plano, si no el ícono entero. */
    private fun drawGlyph(c: Canvas, d: Drawable, size: Int, inner: Float, adaptiveFilter: ColorMatrixColorFilter, legacyFilter: ColorMatrixColorFilter, tmp: Rect) {
        if (d is AdaptiveIconDrawable) {
            val mono = if (Build.VERSION.SDK_INT >= 33) d.monochrome else null
            val big = (size * 1.5f * inner).toInt()
            val o = (size - big) / 2
            tmp.set(o, o, o + big, o + big)
            if (mono != null) {
                mono.bounds = tmp
                mono.colorFilter = PorterDuffColorFilter(glyphColor(adaptiveFilter), PorterDuff.Mode.SRC_IN)
                mono.draw(c)
                mono.colorFilter = null
            } else d.foreground?.let { fg ->
                fg.bounds = tmp
                fg.colorFilter = if (adaptiveFilter === whiteGlyph) silhouette else adaptiveFilter
                fg.draw(c)
                fg.colorFilter = null
            }
        } else drawLegacy(c, d, size, 0.74f * inner, legacyFilter)
    }

    private fun glyphColor(f: ColorMatrixColorFilter) = if (f === whiteGlyph) 0xEBFFFFFF.toInt() else lighten(tint, 0.15f)

    /** Sombra difusa bajo el ícono: se pinta una vez por tamaño, con el centro vaciado. */
    fun shadow(size: Int): Bitmap = synchronized(shadows) { shadows[size] } ?: makeShadow(size).also { b -> synchronized(shadows) { if (shadows.size > 24) shadows.clear(); shadows[size] = b } }

    private fun makeShadow(size: Int): Bitmap {
        val pad = (size * 0.22f).toInt()
        val full = size + pad * 2
        val b = Bitmap.createBitmap(full, full, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x52000000
            maskFilter = BlurMaskFilter(size * 0.09f, BlurMaskFilter.Blur.NORMAL)
        }
        c.save(); c.translate(pad.toFloat(), pad + size * 0.05f)
        c.drawPath(outline(size), p)
        c.restore()
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        c.save(); c.translate(pad.toFloat(), pad.toFloat()); c.scale((size - 2f) / size, (size - 2f) / size, size / 2f, size / 2f)
        c.drawPath(outline(size), clear)
        c.restore()
        return b
    }
    fun shadowPad(size: Int) = (size * 0.22f).toInt()

    // ------------------------------------------------------------ matrices de color

    /** Primer plano a blanco conservando el alfa. */
    private val silhouette = ColorMatrixColorFilter(floatArrayOf(
        0f, 0f, 0f, 0f, 255f,
        0f, 0f, 0f, 0f, 255f,
        0f, 0f, 0f, 0f, 255f,
        0f, 0f, 0f, 0.92f, 0f))
    private val whiteGlyph = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    /** Íconos antiguos en cristal: escala de grises clara y algo translúcida. */
    private val legacyGlass = ColorMatrixColorFilter(ColorMatrix().apply {
        setSaturation(0f)
        postConcat(ColorMatrix(floatArrayOf(1.1f, 0f, 0f, 0f, 30f, 0f, 1.1f, 0f, 0f, 30f, 0f, 0f, 1.1f, 0f, 30f, 0f, 0f, 0f, 0.86f, 0f)))
    })
    /** Modo oscuro: el dibujo un poco más brillante para que destaque sobre el carbón. */
    private val darkBoost = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(1.08f, 0f, 0f, 0f, 8f, 0f, 1.08f, 0f, 0f, 8f, 0f, 0f, 1.08f, 0f, 8f, 0f, 0f, 0f, 1f, 0f)))
    private val darkLegacy = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(0.88f, 0f, 0f, 0f, 0f, 0f, 0.88f, 0f, 0f, 0f, 0f, 0f, 0.88f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))

    private var tintFor = 0
    private var tintFilter: ColorMatrixColorFilter? = null

    /** Matriz uniforme: luminancia del ícono → tono elegido (las luces quedan en el color, las sombras más oscuras). */
    @Synchronized
    fun tintMatrix(color: Int): ColorMatrixColorFilter {
        if (color == tintFor) tintFilter?.let { return it }
        val r = Color.red(color) / 255f; val g = Color.green(color) / 255f; val b = Color.blue(color) / 255f
        val k = 0.85f / 255f * 255f
        fun row(ch: Float) = floatArrayOf(0.299f * ch * k, 0.587f * ch * k, 0.114f * ch * k, 0f, 34f * ch)
        val m = row(r) + row(g) + row(b) + floatArrayOf(0f, 0f, 0f, 1f, 0f)
        tintFor = color
        return ColorMatrixColorFilter(m).also { tintFilter = it }
    }

    fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

    fun lighten(c: Int, t: Float) = blend(c, Color.WHITE, t)

    /** Clave de caché de una app (cambia si se le pone un ícono propio). */
    fun keyOf(a: dev.obed.miaulauncher.AppV) = "${a.key}|${a.iconPath ?: ""}"

    /** Tamaño base de los íconos del escritorio (60 pt de iOS ≈ 58 dp en el A06). */
    val baseSize get() = if (Style.classic) 54.dp else 58.dp
}
