package dev.obed.miaulauncher.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.sin

/**
 * Símbolos de línea al estilo SF Symbols, dibujados con trazos (sin recursos ni fuentes extra).
 * Se escalan a cualquier tamaño y toman el color que se les pida.
 */
class Glyph(val kind: Kind, color: Int, private val weight: Float = 0.085f) : Drawable() {
    enum class Kind {
        SEARCH, PLUS, MINUS, CLOSE, CHECK, TRASH, EDIT, LOCK, UNLOCK, INFO, GRID, PALETTE, MORE, HOME,
        DOCK, HIDE, GLOBE, GEAR, FOLDER, RESIZE, WIDGET, FILE, APPS, CHEVRON, MIC, WALLPAPER, PAGE, REMOVE_PAGE, STAR,
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
    private val path = Path()
    private val r = RectF()

    var color: Int
        get() = p.color
        set(v) { p.color = v; fill.color = v; invalidateSelf() }

    override fun getIntrinsicWidth() = -1
    override fun getIntrinsicHeight() = -1

    override fun draw(c: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()).toFloat()
        if (s <= 0f) return
        c.save()
        c.translate(b.exactCenterX() - s / 2f, b.exactCenterY() - s / 2f)
        p.strokeWidth = s * weight
        fun X(f: Float) = f * s
        path.reset()
        when (kind) {
            Kind.SEARCH -> {
                c.drawCircle(X(.42f), X(.42f), X(.26f), p)
                c.drawLine(X(.62f), X(.62f), X(.86f), X(.86f), p)
            }
            Kind.PLUS -> { c.drawLine(X(.5f), X(.18f), X(.5f), X(.82f), p); c.drawLine(X(.18f), X(.5f), X(.82f), X(.5f), p) }
            Kind.MINUS -> c.drawLine(X(.22f), X(.5f), X(.78f), X(.5f), p)
            Kind.CLOSE -> { c.drawLine(X(.24f), X(.24f), X(.76f), X(.76f), p); c.drawLine(X(.76f), X(.24f), X(.24f), X(.76f), p) }
            Kind.CHECK -> { path.moveTo(X(.2f), X(.52f)); path.lineTo(X(.42f), X(.74f)); path.lineTo(X(.82f), X(.28f)); c.drawPath(path, p) }
            Kind.TRASH -> {
                c.drawLine(X(.18f), X(.26f), X(.82f), X(.26f), p)
                path.moveTo(X(.38f), X(.26f)); path.lineTo(X(.4f), X(.14f)); path.lineTo(X(.6f), X(.14f)); path.lineTo(X(.62f), X(.26f)); c.drawPath(path, p)
                path.reset(); path.moveTo(X(.26f), X(.3f)); path.lineTo(X(.3f), X(.86f)); path.lineTo(X(.7f), X(.86f)); path.lineTo(X(.74f), X(.3f)); c.drawPath(path, p)
                c.drawLine(X(.44f), X(.42f), X(.44f), X(.72f), p); c.drawLine(X(.56f), X(.42f), X(.56f), X(.72f), p)
            }
            Kind.EDIT -> {
                path.moveTo(X(.2f), X(.8f)); path.lineTo(X(.24f), X(.62f)); path.lineTo(X(.66f), X(.2f)); path.lineTo(X(.8f), X(.34f))
                path.lineTo(X(.38f), X(.76f)); path.close(); c.drawPath(path, p)
                c.drawLine(X(.58f), X(.28f), X(.72f), X(.42f), p)
            }
            Kind.LOCK, Kind.UNLOCK -> {
                r.set(X(.22f), X(.44f), X(.78f), X(.86f)); c.drawRoundRect(r, X(.08f), X(.08f), p)
                r.set(X(.33f), X(.14f), X(.67f), X(.58f))
                if (kind == Kind.LOCK) c.drawArc(r, 180f, 180f, false, p) else c.drawArc(r.apply { offset(X(.16f), 0f) }, 200f, 160f, false, p)
                if (kind == Kind.LOCK) { c.drawLine(X(.33f), X(.36f), X(.33f), X(.44f), p); c.drawLine(X(.67f), X(.36f), X(.67f), X(.44f), p) }
                fill.alpha = p.alpha; c.drawCircle(X(.5f), X(.64f), X(.05f), fill)
            }
            Kind.INFO -> {
                c.drawCircle(X(.5f), X(.5f), X(.36f), p)
                c.drawLine(X(.5f), X(.46f), X(.5f), X(.7f), p)
                c.drawCircle(X(.5f), X(.32f), X(.045f), fill)
            }
            Kind.GRID, Kind.APPS -> {
                val g = if (kind == Kind.GRID) 2 else 3
                val cell = .64f / g
                for (i in 0 until g) for (j in 0 until g) {
                    r.set(X(.18f + i * cell + .03f), X(.18f + j * cell + .03f), X(.18f + (i + 1) * cell - .03f), X(.18f + (j + 1) * cell - .03f))
                    c.drawRoundRect(r, X(.05f), X(.05f), p)
                }
            }
            Kind.PALETTE -> {
                c.drawCircle(X(.5f), X(.5f), X(.34f), p)
                for (k in 0 until 4) {
                    val a = Math.toRadians(200.0 + k * 45.0)
                    c.drawCircle(X(.5f + .19f * cos(a).toFloat()), X(.5f + .19f * sin(a).toFloat()), X(.045f), fill)
                }
                c.drawCircle(X(.6f), X(.66f), X(.07f), p)
            }
            Kind.MORE -> for (k in 0 until 3) c.drawCircle(X(.24f + k * .26f), X(.5f), X(.06f), fill)
            Kind.HOME -> {
                path.moveTo(X(.16f), X(.48f)); path.lineTo(X(.5f), X(.18f)); path.lineTo(X(.84f), X(.48f)); c.drawPath(path, p)
                path.reset(); path.moveTo(X(.26f), X(.4f)); path.lineTo(X(.26f), X(.84f)); path.lineTo(X(.74f), X(.84f)); path.lineTo(X(.74f), X(.4f)); c.drawPath(path, p)
            }
            Kind.DOCK -> {
                r.set(X(.14f), X(.6f), X(.86f), X(.84f)); c.drawRoundRect(r, X(.12f), X(.12f), p)
                for (k in 0 until 3) c.drawCircle(X(.32f + k * .18f), X(.72f), X(.035f), fill)
                r.set(X(.3f), X(.16f), X(.7f), X(.48f)); c.drawRoundRect(r, X(.06f), X(.06f), p)
            }
            Kind.HIDE -> {
                path.moveTo(X(.12f), X(.5f)); path.quadTo(X(.5f), X(.12f), X(.88f), X(.5f)); path.quadTo(X(.5f), X(.88f), X(.12f), X(.5f)); c.drawPath(path, p)
                c.drawCircle(X(.5f), X(.5f), X(.12f), p)
                c.drawLine(X(.2f), X(.2f), X(.8f), X(.8f), p)
            }
            Kind.GLOBE -> {
                c.drawCircle(X(.5f), X(.5f), X(.36f), p)
                r.set(X(.34f), X(.14f), X(.66f), X(.86f)); c.drawOval(r, p)
                c.drawLine(X(.14f), X(.5f), X(.86f), X(.5f), p)
            }
            Kind.GEAR -> {
                c.drawCircle(X(.5f), X(.5f), X(.14f), p)
                c.drawCircle(X(.5f), X(.5f), X(.28f), p)
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0)
                    c.drawLine(X(.5f + .28f * cos(a).toFloat()), X(.5f + .28f * sin(a).toFloat()), X(.5f + .38f * cos(a).toFloat()), X(.5f + .38f * sin(a).toFloat()), p)
                }
            }
            Kind.FOLDER -> {
                path.moveTo(X(.14f), X(.32f)); path.lineTo(X(.14f), X(.8f)); path.lineTo(X(.86f), X(.8f)); path.lineTo(X(.86f), X(.36f))
                path.lineTo(X(.5f), X(.36f)); path.lineTo(X(.42f), X(.24f)); path.lineTo(X(.16f), X(.24f)); path.close(); c.drawPath(path, p)
            }
            Kind.RESIZE -> {
                path.moveTo(X(.3f), X(.78f)); path.quadTo(X(.78f), X(.78f), X(.78f), X(.3f)); c.drawPath(path, p)
            }
            Kind.WIDGET -> {
                r.set(X(.16f), X(.16f), X(.46f), X(.46f)); c.drawRoundRect(r, X(.06f), X(.06f), p)
                r.set(X(.54f), X(.16f), X(.84f), X(.46f)); c.drawRoundRect(r, X(.06f), X(.06f), p)
                r.set(X(.16f), X(.54f), X(.84f), X(.84f)); c.drawRoundRect(r, X(.06f), X(.06f), p)
            }
            Kind.FILE -> {
                path.moveTo(X(.26f), X(.14f)); path.lineTo(X(.58f), X(.14f)); path.lineTo(X(.76f), X(.32f)); path.lineTo(X(.76f), X(.86f))
                path.lineTo(X(.26f), X(.86f)); path.close(); c.drawPath(path, p)
                path.reset(); path.moveTo(X(.58f), X(.14f)); path.lineTo(X(.58f), X(.32f)); path.lineTo(X(.76f), X(.32f)); c.drawPath(path, p)
            }
            Kind.CHEVRON -> { path.moveTo(X(.38f), X(.2f)); path.lineTo(X(.66f), X(.5f)); path.lineTo(X(.38f), X(.8f)); c.drawPath(path, p) }
            Kind.MIC -> {
                r.set(X(.38f), X(.14f), X(.62f), X(.6f)); c.drawRoundRect(r, X(.12f), X(.12f), p)
                r.set(X(.26f), X(.3f), X(.74f), X(.72f)); c.drawArc(r, 0f, 180f, false, p)
                c.drawLine(X(.5f), X(.72f), X(.5f), X(.86f), p)
            }
            Kind.WALLPAPER -> {
                r.set(X(.14f), X(.18f), X(.86f), X(.82f)); c.drawRoundRect(r, X(.08f), X(.08f), p)
                path.moveTo(X(.2f), X(.74f)); path.lineTo(X(.42f), X(.48f)); path.lineTo(X(.58f), X(.64f)); path.lineTo(X(.66f), X(.56f)); path.lineTo(X(.8f), X(.72f)); c.drawPath(path, p)
                c.drawCircle(X(.66f), X(.36f), X(.06f), p)
            }
            Kind.PAGE, Kind.REMOVE_PAGE -> {
                r.set(X(.24f), X(.12f), X(.76f), X(.88f)); c.drawRoundRect(r, X(.08f), X(.08f), p)
                c.drawLine(X(.38f), X(.5f), X(.62f), X(.5f), p)
                if (kind == Kind.PAGE) c.drawLine(X(.5f), X(.38f), X(.5f), X(.62f), p)
            }
            Kind.STAR -> {
                for (k in 0 until 10) {
                    val a = Math.toRadians(-90.0 + k * 36.0)
                    val rad = if (k % 2 == 0) .38f else .16f
                    val x = X(.5f + rad * cos(a).toFloat()); val y = X(.53f + rad * sin(a).toFloat())
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); c.drawPath(path, p)
            }
        }
        c.restore()
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha; fill.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { p.colorFilter = colorFilter; fill.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
