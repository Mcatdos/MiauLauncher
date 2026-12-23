package dev.obed.miaulauncher.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import dev.obed.miaulauncher.PALETTE
import dev.obed.miaulauncher.dialog
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.rounded

/** Selector de color completo: tono, saturación, brillo, transparencia, código hex y atajos. */
object ColorPicker {
    fun show(ctx: Context, title: String, initial: Int, allowAlpha: Boolean = true, onPick: (Int) -> Unit) {
        val hsv = FloatArray(3).also { Color.colorToHSV(initial, it) }
        var alpha = Color.alpha(initial)
        var updating = false

        val preview = View(ctx)
        val hex = EditText(ctx).apply { setSingleLine(); textSize = 15f }
        lateinit var hue: SeekBar; lateinit var sat: SeekBar; lateinit var value: SeekBar; lateinit var alphaBar: SeekBar

        fun color() = Color.HSVToColor(alpha, hsv)
        fun refresh(fromHex: Boolean = false) {
            updating = true
            val c = color()
            preview.background = rounded(c, 18f).apply { setStroke(1.dp, 0x55FFFFFF) }
            sat.progressDrawable = gradient(Color.HSVToColor(floatArrayOf(hsv[0], 0f, hsv[2])), Color.HSVToColor(floatArrayOf(hsv[0], 1f, hsv[2])))
            value.progressDrawable = gradient(Color.BLACK, Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f)))
            alphaBar.progressDrawable = gradient(Color.TRANSPARENT, Color.HSVToColor(hsv))
            if (!fromHex) hex.setText(String.format("#%08X", c))
            updating = false
        }

        fun bar(max: Int, v: Int, bg: GradientDrawable?, onChange: (Int) -> Unit) = SeekBar(ctx).apply {
            this.max = max; progress = v
            if (bg != null) progressDrawable = bg
            minHeight = 12.dp; maxHeight = 12.dp
            setPadding(16.dp, 14.dp, 16.dp, 14.dp)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user && !updating) { onChange(p); refresh() } }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val rainbow = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED)).apply { cornerRadius = 8f.dp }
        hue = bar(360, hsv[0].toInt(), rainbow) { hsv[0] = it.toFloat() }
        sat = bar(100, (hsv[1] * 100).toInt(), null) { hsv[1] = it / 100f }
        value = bar(100, (hsv[2] * 100).toInt(), null) { hsv[2] = it / 100f }
        alphaBar = bar(255, alpha, null) { alpha = it }

        hex.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (updating) return
                val t = s?.toString()?.trim().orEmpty()
                val parsed = runCatching { Color.parseColor(if (t.startsWith("#")) t else "#$t") }.getOrNull() ?: return
                Color.colorToHSV(parsed, hsv); alpha = Color.alpha(parsed)
                updating = true
                hue.progress = hsv[0].toInt(); sat.progress = (hsv[1] * 100).toInt(); value.progress = (hsv[2] * 100).toInt(); alphaBar.progress = alpha
                updating = false
                refresh(fromHex = true)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        val swatches = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            (listOf(Color.WHITE, Color.BLACK) + PALETTE).forEach { c ->
                addView(View(ctx).apply {
                    background = rounded(c, 14f).apply { setStroke(1.dp, 0x44FFFFFF) }
                    setOnClickListener { Color.colorToHSV(c, hsv); hue.progress = hsv[0].toInt(); sat.progress = (hsv[1] * 100).toInt(); value.progress = (hsv[2] * 100).toInt(); refresh() }
                }, LinearLayout.LayoutParams(0, 26.dp, 1f).apply { setMargins(3.dp, 0, 3.dp, 0) })
            }
        }

        fun label(t: String) = TextView(ctx).apply { text = t; textSize = 13f; this.alpha = 0.75f; setPadding(16.dp, 6.dp, 0, 0) }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp, 12.dp, 20.dp, 0)
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(preview, LinearLayout.LayoutParams(64.dp, 44.dp).apply { marginEnd = 12.dp })
                addView(hex, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(label("Tono")); addView(hue)
            addView(label("Saturación")); addView(sat)
            addView(label("Brillo")); addView(value)
            if (allowAlpha) { addView(label("Opacidad")); addView(alphaBar) }
            addView(swatches, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp })
        }
        refresh()
        ctx.dialog().setTitle(title).setView(col)
            .setPositiveButton("Usar") { _, _ -> onPick(color()) }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun gradient(a: Int, b: Int) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(a, b)).apply { cornerRadius = 8f.dp }
}
