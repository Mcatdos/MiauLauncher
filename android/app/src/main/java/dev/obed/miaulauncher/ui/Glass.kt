package dev.obed.miaulauncher.ui

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.core.graphics.drawable.toBitmap
import dev.obed.miaulauncher.dp
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Motor del "Spatial Glassmorphism".
 *
 * Android no deja muestrear lo que hay detrás de una vista, así que el cristal se construye con el propio
 * fondo de pantalla: se lee una vez, se recorta a la pantalla y se guarda una copia muy desenfocada y con
 * más saturación (vibrancy). Cada panel de cristal dibuja el trozo de esa copia que queda debajo de él,
 * calculado con su matriz global, así que el desenfoque "sigue" al panel cuando se mueve o crece.
 * Coste por frame: un drawBitmap con filtro. Coste al cambiar de fondo: ~10 ms en el A06.
 *
 * Fuentes del fondo (en orden):
 *  1. El fondo del sistema (Android 13+ lo protege: requiere «Acceso a todos los archivos»).
 *  2. Una imagen elegida en MiauLauncher (se pone también como fondo del sistema, así coinciden).
 *  3. Sin fuente: velo translúcido + desenfoque de ventana del sistema cuando el teléfono lo permite.
 */
@SuppressLint("StaticFieldLeak")
object Glass {
    /** Reducción del fondo antes de desenfocar: 1/8 de la pantalla ≈ desenfoque gaussiano de ~60 px. */
    private const val DOWNSCALE = 8

    @Volatile var sharp: Bitmap? = null; private set
    @Volatile var blurred: Bitmap? = null; private set
    var screenW = 720; private set
    var screenH = 1600; private set
    /** Material oscuro (modo oscuro y tintado). */
    var dark = false
    /** Opacidad del velo (1 = estándar). */
    var intensity = 1f
    var lastError: String? = null; private set

    val hasBackdrop get() = blurred != null

    private lateinit var app: Context
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var settingOwnWallpaper = 0L

    fun init(ctx: Context) {
        app = ctx.applicationContext
        val dm = app.resources.displayMetrics
        screenW = dm.widthPixels; screenH = dm.heightPixels
        runCatching {
            WallpaperManager.getInstance(app).addOnColorsChangedListener({ _, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) onSystemWallpaperChanged()
            }, main)
        }
        reload()
    }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    fun setScreen(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || (w == screenW && h == screenH)) return
        screenW = w; screenH = h
        reload()
    }

    private val customFile get() = File(app.filesDir, "glass_wallpaper.png")

    private fun onSystemWallpaperChanged() {
        // Si el cambio no lo hicimos nosotros y no podemos leer el fondo del sistema, la copia propia ya no coincide.
        if (System.currentTimeMillis() - settingOwnWallpaper > 15_000 && !canReadSystemWallpaper()) customFile.delete()
        reload()
    }

    /** ¿La última lectura vino del fondo del sistema? (Volver a leerlo aquí decodificaría la imagen en el hilo de la interfaz.) */
    @Volatile private var systemReadable = false
    fun canReadSystemWallpaper() = systemReadable

    fun reload() = io.execute {
        val src = runCatching { load() }.onFailure { lastError = it.message }.getOrNull()
        val s = src?.let { centerCrop(it, screenW, screenH) }
        // WallpaperManager guarda en memoria el fondo a tamaño completo; ya no hace falta.
        runCatching { WallpaperManager.getInstance(app).forgetLoadedWallpaper() }
        val b = s?.let { makeBlur(it) }
        main.post {
            sharp = s; blurred = b
            listeners.forEach { it() }
        }
    }

    private fun load(): Bitmap? {
        val wm = WallpaperManager.getInstance(app)
        val system: Bitmap? = try {
            if (wm.wallpaperInfo != null) null // fondo animado: no hay imagen fija que muestrear
            else wm.peekDrawable()?.let { d -> d.toBitmap(d.intrinsicWidth.coerceIn(1, 4096), d.intrinsicHeight.coerceIn(1, 4096), Bitmap.Config.ARGB_8888) }
        } catch (e: SecurityException) {
            lastError = "sin permiso"; null
        }
        systemReadable = system != null
        if (system != null) { lastError = null; return system }
        val f = customFile
        return if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.absolutePath) else null
    }

    /** Guarda una imagen propia como fuente del cristal y la pone de fondo del sistema (permiso normal SET_WALLPAPER). */
    fun useCustom(bmp: Bitmap, alsoSystem: Boolean, done: (Boolean) -> Unit) = io.execute {
        val ok = runCatching {
            customFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
            if (alsoSystem) {
                settingOwnWallpaper = System.currentTimeMillis()
                WallpaperManager.getInstance(app).setBitmap(bmp, null, true, WallpaperManager.FLAG_SYSTEM)
            }
        }.isSuccess
        reload()
        main.post { done(ok) }
    }

    fun clearCustom() { customFile.delete(); reload() }

    private fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val scale = max(w / src.width.toFloat(), h / src.height.toFloat())
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val m = Matrix().apply {
            setScale(scale, scale)
            postTranslate((w - src.width * scale) / 2f, (h - src.height * scale) / 2f)
        }
        c.drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    private fun makeBlur(s: Bitmap): Bitmap {
        val w = (s.width / DOWNSCALE).coerceAtLeast(8)
        val h = (s.height / DOWNSCALE).coerceAtLeast(8)
        val small = Bitmap.createScaledBitmap(s, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        // Tres pasadas de caja ≈ gaussiano.
        repeat(3) { boxBlur(px, w, h, 4) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        // Vibrancy: más saturación y un pelo más de brillo, como el material de visionOS.
        val vib = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cm = ColorMatrix().apply { setSaturation(1.45f) }
        cm.postConcat(ColorMatrix(floatArrayOf(1.04f, 0f, 0f, 0f, 6f, 0f, 1.04f, 0f, 0f, 6f, 0f, 0f, 1.04f, 0f, 6f, 0f, 0f, 0f, 1f, 0f)))
        Canvas(vib).drawBitmap(out, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
        return vib
    }

    /** Desenfoque de caja separable con sumas corridas (O(n) por radio). */
    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        val div = 2 * r + 1
        for (y in 0 until h) {
            var sr = 0; var sg = 0; var sb = 0
            val row = y * w
            for (i in -r..r) { val c = px[row + i.coerceIn(0, w - 1)]; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
            for (x in 0 until w) {
                tmp[row + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val a = px[row + (x - r).coerceIn(0, w - 1)]; val b = px[row + (x + r + 1).coerceIn(0, w - 1)]
                sr += ((b shr 16) and 255) - ((a shr 16) and 255)
                sg += ((b shr 8) and 255) - ((a shr 8) and 255)
                sb += (b and 255) - (a and 255)
            }
        }
        for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) { val c = tmp[i.coerceIn(0, h - 1) * w + x]; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
            for (y in 0 until h) {
                px[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val a = tmp[(y - r).coerceIn(0, h - 1) * w + x]; val b = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sr += ((b shr 16) and 255) - ((a shr 16) and 255)
                sg += ((b shr 8) and 255) - ((a shr 8) and 255)
                sb += (b and 255) - (a and 255)
            }
        }
    }

    // ------------------------------------------------------------------ materiales

    enum class Material { THIN, CHROME, REGULAR, ICON, PAGE }

    /** Velo que se pinta encima del fondo desenfocado. */
    fun veil(m: Material): Int {
        val k = intensity
        val withBlur = hasBackdrop
        return when (m) {
            Material.THIN -> if (dark) argb(if (withBlur) 0.24f * k else 0.42f * k, 0, 0, 0) else argb(if (withBlur) 0.16f * k else 0.26f * k, 255, 255, 255)
            Material.ICON -> if (dark) argb(if (withBlur) 0.20f * k else 0.38f * k, 30, 30, 32) else argb(if (withBlur) 0.20f * k else 0.30f * k, 255, 255, 255)
            Material.CHROME -> if (dark) argb(if (withBlur) 0.30f * k else 0.50f * k, 0, 0, 0) else argb(if (withBlur) 0.24f * k else 0.32f * k, 255, 255, 255)
            Material.PAGE -> if (dark) argb(if (withBlur) 0.42f * k else 0.62f, 0, 0, 0) else argb(if (withBlur) 0.20f * k else 0.48f, 0, 0, 0)
            Material.REGULAR -> if (dark) argb(if (withBlur) 0.68f else 0.92f, 28, 28, 30) else argb(if (withBlur) 0.62f else 0.92f, 246, 246, 248)
        }
    }

    /** Texto principal sobre un material. */
    fun onMaterial(m: Material): Int = if (m == Material.REGULAR && !dark) 0xFF1C1C1E.toInt() else Color.WHITE
    fun onMaterialSecondary(m: Material): Int = if (m == Material.REGULAR && !dark) 0x993C3C43.toInt() else 0xB3FFFFFF.toInt()
    fun separator(m: Material): Int = if (m == Material.REGULAR && !dark) 0x2E3C3C43 else 0x26FFFFFF

    private fun argb(a: Float, r: Int, g: Int, b: Int) = Color.argb((a.coerceIn(0f, 1f) * 255).roundToInt(), r, g, b)
}

/**
 * Panel de cristal: fondo desenfocado + velo + borde especular de 1 dp (blanco 35 % arriba a la izquierda
 * que se desvanece hacia abajo a la derecha, como la luz refractada en el canto de un vidrio).
 */
class GlassDrawable(
    private val host: View,
    var material: Glass.Material = Glass.Material.THIN,
    /** Radio en px; negativo = cápsula (radio = alto / 2). */
    var radius: Float = 22f.dp,
    var squircle: Boolean = false,
) : Drawable() {
    var border = true
    /** Se pone en true al dibujarse; si nadie lo dibuja no hace falta seguir su posición. */
    var used = false
    /** Multiplicador extra del velo (p. ej. para resaltar al presionar). */
    var veilBoost = 1f; set(v) { field = v; invalidateSelf() }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f.dp }
    private val path = Path()
    private val rect = RectF()
    private val global = Matrix()
    private val inverse = Matrix()
    private val toScreen = Matrix()
    private val last = FloatArray(9)
    private val now = FloatArray(9)
    private var shaderFor = -1L
    private var alphaMul = 255

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        // El cristal depende de dónde está el panel: si se movió, escaló o cambió de página, se redibuja.
        if (used) {
            global.reset()
            host.transformMatrixToGlobal(global)
            global.getValues(now)
            if (!now.contentEquals(last)) { now.copyInto(last); invalidateSelf() }
        }
        true
    }
    private val backdropListener: () -> Unit = { invalidateSelf() }

    init {
        if (host.isAttachedToWindow) attach()
        host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = attach()
            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.removeOnPreDrawListener(preDraw)
                Glass.removeListener(backdropListener)
            }
        })
    }

    private fun attach() {
        host.viewTreeObserver.removeOnPreDrawListener(preDraw)
        host.viewTreeObserver.addOnPreDrawListener(preDraw)
        Glass.removeListener(backdropListener)
        Glass.addListener(backdropListener)
    }

    fun shapePath(b: Rect): Path {
        path.reset()
        rect.set(b)
        when {
            squircle -> path.addPath(Squircle.path(b.width().toFloat(), b.height().toFloat()), b.left.toFloat(), b.top.toFloat())
            radius < 0 -> path.addRoundRect(rect, b.height() / 2f, b.height() / 2f, Path.Direction.CW)
            else -> path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        }
        return path
    }

    private var shader: BitmapShader? = null
    private var shaderBmp: Bitmap? = null

    /** Rellena la forma con [p] sin recortar el lienzo (clipPath es caro en la GPU; un shader no). */
    private fun fillShape(c: Canvas, b: Rect, p: Paint) {
        when {
            squircle -> { c.save(); c.translate(b.left.toFloat(), b.top.toFloat()); p.shader?.let { sh ->
                    sh.getLocalMatrix(tmpM); tmpM.postTranslate(-b.left.toFloat(), -b.top.toFloat()); sh.setLocalMatrix(tmpM) }
                c.drawPath(Squircle.path(b.width().toFloat(), b.height().toFloat()), p); c.restore() }
            else -> {
                rect.set(b)
                val r = if (radius < 0) b.height() / 2f else radius
                c.drawRoundRect(rect, r, r, p)
            }
        }
    }
    private val tmpM = Matrix()

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        used = true
        val blurred = Glass.blurred
        if (blurred != null) {
            if (shaderBmp !== blurred) {
                shaderBmp = blurred
                shader = BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            global.reset()
            host.transformMatrixToGlobal(global)
            if (global.invert(inverse)) {
                // bitmap → pantalla → coordenadas locales del panel
                toScreen.setScale(Glass.screenW / blurred.width.toFloat(), Glass.screenH / blurred.height.toFloat())
                toScreen.postConcat(inverse)
                shader!!.setLocalMatrix(toScreen)
                bmpPaint.shader = shader
                bmpPaint.alpha = alphaMul
                fillShape(c, b, bmpPaint)
            }
        }
        var veil = Glass.veil(material)
        if (veilBoost != 1f) veil = Color.argb((Color.alpha(veil) * veilBoost).roundToInt().coerceIn(0, 255), Color.red(veil), Color.green(veil), Color.blue(veil))
        fill.color = veil
        fill.alpha = fill.alpha * alphaMul / 255
        fillShape(c, b, fill)
        if (border) {
            val key = (b.width().toLong() shl 32) or b.height().toLong()
            if (key != shaderFor) {
                shaderFor = key
                // El squircle se pinta con el lienzo ya trasladado a su esquina: su degradado parte de 0.
                val l = if (squircle) 0f else b.left.toFloat(); val t = if (squircle) 0f else b.top.toFloat()
                stroke.shader = LinearGradient(l, t, l + b.width(), t + b.height(),
                    intArrayOf(0x59FFFFFF, 0x14FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            }
            stroke.alpha = alphaMul
            val inset = stroke.strokeWidth / 2f
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            if (squircle) {
                c.save(); c.translate(b.left + inset, b.top + inset)
                c.drawPath(Squircle.path(b.width() - inset * 2, b.height() - inset * 2), stroke)
                c.restore()
            } else {
                val r = if (radius < 0) rect.height() / 2f else (radius - inset).coerceAtLeast(0f)
                c.drawRoundRect(rect, r, r, stroke)
            }
        }
    }

    override fun setAlpha(alpha: Int) { alphaMul = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (squircle && Build.VERSION.SDK_INT >= 30) outline.setPath(shapePath(b))
        else outline.setRoundRect(b, if (radius < 0) b.height() / 2f else radius)
    }
}

/** Contenedor con fondo de cristal que recorta a sus hijos con la misma forma. */
open class GlassFrame(ctx: Context, material: Glass.Material = Glass.Material.THIN, radius: Float = 22f.dp) : FrameLayout(ctx) {
    val glass = GlassDrawable(this, material, radius)

    init {
        background = glass
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                reveal?.let { v -> outline.setRoundRect(v.left.toInt(), v.top.toInt(), v.right.toInt(), v.bottom.toInt(), revealRadius); return }
                val r = if (glass.radius < 0) view.height / 2f else glass.radius
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        clipToOutline = true
    }

    fun setRadius(r: Float) { glass.radius = r; invalidateOutline(); invalidate() }

    private var reveal: android.graphics.RectF? = null
    private var revealRadius = 0f

    /** Recorta el panel a [rect] (coordenadas locales) para animar su forma; null = forma completa. */
    fun setReveal(rect: android.graphics.RectF?, radius: Float = 0f) {
        reveal = rect; revealRadius = radius; invalidateOutline()
    }
}

/**
 * Superelipse continua (|x|ⁿ + |y|ⁿ = 1, n = 5): la curva de los íconos de Apple, sin el "codo" que deja
 * un rectángulo redondeado normal. Se calcula una vez por tamaño.
 */
object Squircle {
    private const val N = 5.0
    private val cache = HashMap<Long, Path>()

    /** También la llaman los hilos que pintan íconos. */
    @Synchronized
    fun path(w: Float, h: Float): Path {
        val key = (w.roundToInt().toLong() shl 32) or h.roundToInt().toLong()
        cache[key]?.let { return it }
        val p = Path()
        val steps = 96
        val a = w / 2f; val b = h / 2f
        for (i in 0..steps) {
            val t = 2 * Math.PI * i / steps
            val c = Math.cos(t); val s = Math.sin(t)
            val x = a + a * Math.signum(c) * Math.pow(Math.abs(c), 2.0 / N)
            val y = b + b * Math.signum(s) * Math.pow(Math.abs(s), 2.0 / N)
            if (i == 0) p.moveTo(x.toFloat(), y.toFloat()) else p.lineTo(x.toFloat(), y.toFloat())
        }
        p.close()
        if (cache.size > 64) cache.clear()
        cache[key] = p
        return p
    }
}
