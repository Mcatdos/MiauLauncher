package dev.obed.miaulauncher.ui

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.rounded

/** Menú contextual flotante que "brota" del ícono con un rebote. */
object ActionMenu {
    fun show(anchor: View, actions: List<Action>, header: List<Action> = emptyList()): PopupWindow {
        val ctx = anchor.context
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xF2202026.toInt(), 22f)
            setPadding(0, 6.dp, 0, 6.dp)
        }
        lateinit var popup: PopupWindow
        fun row(a: Action) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16.dp, 11.dp, 22.dp, 11.dp)
            isClickable = true
            background = android.util.TypedValue().let { tv ->
                ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                ctx.getDrawable(tv.resourceId)
            }
            val fg = if (a.destructive) 0xFFFF6B5E.toInt() else 0xFFF2F2F2.toInt()
            val ic: Drawable? = a.icon ?: a.glyph?.let { Glyph(it, fg, 0.08f) }
            if (ic != null) addView(ImageView(ctx).apply { setImageDrawable(ic) }, LinearLayout.LayoutParams(22.dp, 22.dp).apply { marginEnd = 12.dp })
            addView(TextView(ctx).apply {
                text = a.label; textSize = 15f; setTextColor(fg); typeface = Style.uiTypeface
            })
            setOnClickListener { popup.dismiss(); a.onClick() }
        }
        header.forEach { col.addView(row(it)) }
        if (header.isNotEmpty()) col.addView(View(ctx).apply { setBackgroundColor(0x22FFFFFF) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1.dp).apply { setMargins(12.dp, 4.dp, 12.dp, 4.dp) })
        actions.forEach { col.addView(row(it)) }

        val scroll = ScrollView(ctx).apply { addView(col); isVerticalScrollBarEnabled = false; elevation = 12f.dp }
        val box = android.widget.FrameLayout(ctx).apply { setPadding(10.dp, 10.dp, 10.dp, 10.dp); clipToPadding = false; addView(scroll) }
        popup = PopupWindow(box, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            animationStyle = 0
        }
        box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val r = Rect().also { anchor.getGlobalVisibleRect(it) }
        val root = anchor.rootView
        val h = box.measuredHeight.coerceAtMost(root.height * 2 / 3)
        val w = box.measuredWidth
        val x = (r.centerX() - w / 2).coerceIn(0, (root.width - w).coerceAtLeast(0))
        val above = r.top - h > 40.dp
        val y = if (above) r.top - h else r.bottom
        popup.height = h
        popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, x, y)
        // Animación de aparición desde el ícono.
        scroll.pivotX = (r.centerX() - x - 10.dp).toFloat().coerceIn(0f, w.toFloat())
        scroll.pivotY = if (above) h.toFloat() else 0f
        scroll.scaleX = 0.7f; scroll.scaleY = 0.7f; scroll.alpha = 0f
        Motion.scale(scroll, 1f); Motion.fade(scroll, 1f)
        return popup
    }
}
