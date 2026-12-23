package dev.obed.miaulauncher.ui

import android.graphics.Path
import android.graphics.Typeface
import android.util.SparseArray
import dev.obed.miaulauncher.Cfg
import dev.obed.miaulauncher.Core
import java.io.File

/**
 * Estilo global derivado de la configuración: forma procedural de íconos (contorno calculado en Rust
 * y guardado en caché por tamaño) y tipografías. Se actualiza con [update] al recargar.
 */
object Style {
    var cfg: Cfg = Cfg.load(); private set
    var labelTypeface: Typeface = Typeface.DEFAULT; private set
    var uiTypeface: Typeface = Typeface.DEFAULT; private set
    private val paths = SparseArray<Path>()
    private val buf = FloatArray(4 * 33 * 2)
    private var key = ""

    val shapeOn get() = cfg.iconShape != "system"
    /** Estilo clásico (Nova, como la 0.2) en vez del espacial. */
    val classic get() = cfg.uiStyle == "classic"
    /** Paneles de cristal: siempre en iOS, opcional en clásico. */
    val glassOn get() = !classic || cfg.classicGlass
    /** Interacción iOS (Haptic Touch, modo edición, Spotlight): siempre en iOS, opcional en clásico. */
    val iosMotion get() = !classic || cfg.classicIosMotion

    @Synchronized
    fun update(c: Cfg = Cfg.load()) {
        cfg = c
        val k = "${c.shapeRadii.joinToString()}|${c.shapeExponent}|${c.iconShape}"
        if (k != key) { key = k; paths.clear() }
        labelTypeface = Fonts.load(c.labelFont, c.labelFontPath, c.labelBold, c.labelItalic)
        uiTypeface = Fonts.load(c.uiFont, c.uiFontPath, c.uiBold, false)
    }

    /** Contorno en coordenadas locales (0..size). */
    @Synchronized
    fun shapePath(size: Int): Path {
        paths[size]?.let { return it }
        val r = cfg.shapeRadii
        val n = Core.shapeOutline(size.toFloat(), r[0], r[1], r[2], r[3], cfg.shapeExponent, 24, buf)
        val p = Path()
        if (n >= 4) {
            p.moveTo(buf[0], buf[1])
            var i = 2
            while (i + 1 < n) { p.lineTo(buf[i], buf[i + 1]); i += 2 }
            p.close()
        } else p.addRect(0f, 0f, size.toFloat(), size.toFloat(), Path.Direction.CW)
        paths.put(size, p)
        return p
    }

    /** Ajustes rápidos de forma: (nombre, radios por esquina, exponente). */
    val PRESETS: List<Triple<String, FloatArray, Float>> = listOf(
        Triple("Círculo", floatArrayOf(.5f, .5f, .5f, .5f), 2f),
        Triple("Squircle", floatArrayOf(.5f, .5f, .5f, .5f), 4.2f),
        Triple("Redondeado suave", floatArrayOf(.32f, .32f, .32f, .32f), 3.2f),
        Triple("Redondeado", floatArrayOf(.24f, .24f, .24f, .24f), 2f),
        Triple("Cuadrado", floatArrayOf(.06f, .06f, .06f, .06f), 2f),
        Triple("Gota", floatArrayOf(.5f, .5f, .12f, .5f), 2f),
        Triple("Hoja", floatArrayOf(.5f, .1f, .5f, .1f), 2.4f),
        Triple("Boleto (cóncava)", floatArrayOf(.2f, .2f, .2f, .2f), .55f),
        Triple("Bisel", floatArrayOf(.24f, .24f, .24f, .24f), 1f),
        Triple("Pastilla de jabón", floatArrayOf(.5f, .5f, .5f, .5f), 7f),
    )
}

object Fonts {
    /** Familias que trae Android / One UI. */
    val SYSTEM = listOf(
        "sans-serif" to "Sistema",
        "sans-serif-light" to "Ligera",
        "sans-serif-thin" to "Delgada",
        "sans-serif-medium" to "Media",
        "sans-serif-black" to "Negra",
        "sans-serif-condensed" to "Condensada",
        "sans-serif-condensed-light" to "Condensada ligera",
        "serif" to "Serif",
        "monospace" to "Monoespaciada",
        "casual" to "Casual",
        "cursive" to "Cursiva",
        "sans-serif-smallcaps" to "Versalitas",
    )
    private val cache = HashMap<String, Typeface>()

    /** El archivo de [path] cambió. */
    fun forget(path: String) { cache.keys.removeAll { path in it } }

    fun name(family: String, path: String?) =
        if (family == "custom") path?.let { File(it).nameWithoutExtension } ?: "Importada"
        else SYSTEM.firstOrNull { it.first == family }?.second ?: family

    fun load(family: String, path: String?, bold: Boolean, italic: Boolean): Typeface {
        val k = "$family|$path|$bold|$italic"
        return cache.getOrPut(k) {
            val base = if (family == "custom" && path != null) runCatching { Typeface.createFromFile(path) }.getOrNull() ?: Typeface.DEFAULT
            else Typeface.create(family, Typeface.NORMAL)
            val style = (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)
            if (style == 0) base else Typeface.create(base, style)
        }
    }
}
