package dev.obed.miaulauncher.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.drawToBitmap
import dev.obed.miaulauncher.dp
import kotlin.math.max
import kotlin.math.min

data class Action(
    val label: String,
    val icon: Drawable? = null,
    val glyph: Glyph.Kind? = null,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/** Lo que hay detrás de un panel: se desenfoca y oscurece siguiendo un progreso 0..1. */
interface Backdrop {
    fun focus(progress: Float)
    /** El panel terminó: su nivel desaparece del todo (nunca queda un desenfoque "pegado"). */
    fun release() = focus(0f)
}

/**
 * Menú contextual Haptic Touch: el resto de la pantalla se desenfoca y oscurece, el elemento
 * presionado se "levanta" (escala 1.08×) y brota un menú de cristal con los App Shortcuts y las
 * acciones. Todo con el resorte estándar.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HapticMenu private constructor(
    private val root: FrameLayout,
    private val backdrop: Backdrop,
    private val anchor: View,
    private val onDismissed: (() -> Unit)?,
) : FrameLayout(root.context) {

    private val material = Glass.Material.REGULAR
    private val lifted = ImageView(context)
    private val card = GlassFrame(context, material, 14f.dp)
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var closing = false
    private var dead = false
    private var hidAnchor = false
    private val progress = Motion.Value(0f) { p ->
        if (dead) return@Value
        backdrop.focus(p.coerceIn(0f, 1.2f))
        val q = p.coerceAtLeast(0f)
        card.alpha = q.coerceAtMost(1f)
        card.scaleX = 0.35f + 0.65f * q; card.scaleY = 0.35f + 0.65f * q
        val s = 1f + 0.08f * q
        lifted.scaleX = s; lifted.scaleY = s
    }

    var isShowing = false; private set

    private fun build(preview: Bitmap?, previewRect: RectF?, header: List<Action>, actions: List<Action>) {
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) dismiss(); true }
        // Elemento levantado.
        if (preview != null && previewRect != null) {
            lifted.setImageBitmap(preview)
            lifted.elevation = 0f
            addView(lifted, LayoutParams(previewRect.width().toInt(), previewRect.height().toInt()).apply {
                leftMargin = previewRect.left.toInt(); topMargin = previewRect.top.toInt()
            })
            lifted.setOnClickListener { dismiss(); anchor.performClick() }
        }
        // Filas.
        header.forEach { list.addView(row(it)) }
        if (header.isNotEmpty() && actions.isNotEmpty()) list.addView(View(context).apply {
            setBackgroundColor(if (Glass.dark) 0x66000000 else 0x1A000000)
        }, LinearLayout.LayoutParams(-1, 7.dp))
        actions.forEachIndexed { i, a ->
            if (i > 0) list.addView(View(context).apply { setBackgroundColor(Glass.separator(material)) }, LinearLayout.LayoutParams(-1, 1))
            list.addView(row(a))
        }
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(list) }
        card.addView(scroll, LayoutParams(-1, -2))
        card.elevation = 18f.dp
        card.outlineAmbientShadowColor = 0x55000000; card.outlineSpotShadowColor = 0x55000000
        addView(card, LayoutParams(250.dp, -2))
    }

    private fun row(a: Action): View {
        val fg = if (a.destructive) 0xFFFF3B30.toInt() else Glass.onMaterial(material)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 46.dp
            setPadding(16.dp, 10.dp, 14.dp, 10.dp)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(if (Glass.dark) 0x1FFFFFFF else 0x14000000))
                addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
            }
            addView(TextView(context).apply {
                text = a.label; textSize = 16f; setTextColor(fg); typeface = Style.uiTypeface; maxLines = 2
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val icon: Drawable? = a.icon ?: a.glyph?.let { Glyph(it, fg, 0.075f) }
            if (icon != null) addView(ImageView(context).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(21.dp, 21.dp).apply { marginStart = 12.dp })
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                dismiss { a.onClick() }
            }
        }
    }

    private fun place(previewRect: RectF?, focus: RectF) {
        val w = root.width; val h = root.height
        card.measure(MeasureSpec.makeMeasureSpec(250.dp, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        val ch = min(card.measuredHeight, (h * 0.62f).toInt())
        val cw = 250.dp
        val margin = 14.dp
        val top = previewRect ?: focus
        val below = h - top.bottom - margin - 40.dp > ch
        var y = if (below) (top.bottom + 10.dp).toInt() else (top.top - ch - 10.dp).toInt()
        y = y.coerceIn(36.dp, max(36.dp, h - ch - 24.dp))
        val x = (top.centerX() - cw / 2f).toInt().coerceIn(margin, max(margin, w - cw - margin))
        (card.layoutParams as LayoutParams).apply { leftMargin = x; topMargin = y; height = ch }
        card.pivotX = (top.centerX() - x).coerceIn(0f, cw.toFloat())
        card.pivotY = if (below) 0f else ch.toFloat()
    }

    private fun open(previewRect: RectF?, focus: RectF) {
        root.addView(this, LayoutParams(-1, -1))
        isShowing = true
        if (previewRect != null) { hidAnchor = true; Motion.cancel(anchor); anchor.scaleX = 1f; anchor.scaleY = 1f; anchor.alpha = 0f }
        card.alpha = 0f
        post {
            place(previewRect, focus)
            requestLayout()
            progress.animateTo(1f)
        }
    }

    fun dismiss(after: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        isShowing = false
        progress.animateTo(0f, damping = Motion.DAMPING_NONE) { finish() }
        // Red de seguridad: si el resorte no llega a terminar (ventana oculta, etc.), se limpia igual.
        postDelayed({ finish() }, 900)
        after?.invoke()
    }

    private fun finish() {
        if (dead) return
        dead = true
        progress.cancel()
        // Si no lo ocultó este menú, no se toca: puede estar oculto porque se está arrastrando.
        if (hidAnchor) anchor.alpha = 1f
        (parent as? ViewGroup)?.removeView(this)
        backdrop.release()
        onDismissed?.invoke()
    }

    /** Cierre inmediato (cuando el dedo empieza a arrastrar el ícono). */
    fun dismissNow() {
        closing = true
        isShowing = false
        finish()
    }

    companion object {
        fun show(
            root: FrameLayout,
            backdrop: Backdrop,
            anchor: View,
            actions: List<Action>,
            header: List<Action> = emptyList(),
            lift: Boolean = true,
            onDismissed: (() -> Unit)? = null,
        ): HapticMenu {
            val m = HapticMenu(root, backdrop, anchor, onDismissed)
            val loc = IntArray(2)
            val rootLoc = IntArray(2).also { root.getLocationOnScreen(it) }
            anchor.getLocationOnScreen(loc)
            val ax = (loc[0] - rootLoc[0]).toFloat(); val ay = (loc[1] - rootLoc[1]).toFloat()
            val focus = RectF(ax, ay, ax + anchor.width * anchor.scaleX, ay + anchor.height * anchor.scaleY)
            var bmp: Bitmap? = null
            var rect: RectF? = null
            if (lift && anchor.width > 0 && anchor.height > 0) {
                if (anchor is AppIconView) {
                    bmp = anchor.renderIcon()
                    val pad = IconRenderer.shadowPad(anchor.iconRect.width())
                    rect = RectF(ax + anchor.iconRect.left - pad, ay + anchor.iconRect.top - pad, 0f, 0f).apply {
                        right = left + bmp.width; bottom = top + bmp.height
                    }
                    focus.set(ax + anchor.iconRect.left, ay + anchor.iconRect.top, ax + anchor.iconRect.right, ay + anchor.iconRect.bottom)
                } else runCatching { anchor.drawToBitmap() }.getOrNull()?.let { b ->
                    bmp = b; rect = RectF(focus)
                }
            }
            m.build(bmp, rect, header, actions)
            m.open(rect, focus)
            return m
        }
    }
}
