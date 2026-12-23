package dev.obed.miaulauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import dev.obed.miaulauncher.AppV
import dev.obed.miaulauncher.Cfg
import dev.obed.miaulauncher.dp
import kotlin.math.roundToInt

interface CustomizeHost {
    val cfg: Cfg
    fun previewApps(): List<AppV>
    fun makeIcon(app: AppV, sizePx: Int, label: Boolean): AppIconView
    /** Aplica en vivo lo que cambió en [cfg] (y lo guarda). */
    fun applyLook()
    fun pickGlassWallpaper()
    fun requestWallpaperAccess()
    fun glassStatus(): String
    fun openFullSettings()
    /** Cambia entre el estilo espacial (iOS) y el clásico (0.2). */
    fun switchStyle(toClassic: Boolean)
}

/**
 * Centro de personalización rápido (Tintado camaleón): hoja de cristal que sube desde abajo con
 * el resorte estándar. Los cambios se ven al instante en el escritorio que queda detrás.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility", "UseSwitchCompatOrMaterialCode")
class CustomizeSheet(ctx: Context, private val host: CustomizeHost, private val backdrop: Backdrop) : FrameLayout(ctx) {
    private val sheet = GlassFrame(ctx, Glass.Material.REGULAR, 34f.dp)
    private val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dp, 0, 20.dp, 18.dp) }
    /** Agarradera y título: no se desplazan, así arrastrarlos cierra la hoja. */
    private val head = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dp, 10.dp, 20.dp, 0) }
    private var bottomInset = 0
    // Siempre el cfg vigente: applyLook() recarga y reemplaza el objeto del host.
    private val cfg: Cfg get() = host.cfg
    var isOpen = false; private set
    private val progress = Motion.Value(0f) { p ->
        backdrop.focus(p.coerceIn(0f, 1f))
        sheet.translationY = (1f - p) * (sheet.height + bottomInset + 40.dp)
    }

    init {
        visibility = GONE
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) close(); true }
        sheet.isClickable = true
        sheet.elevation = 20f.dp
        // Desplazable: en Clásico + Tintado el contenido no cabe en pantalla.
        sheet.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(head)
            addView(android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(content) })
        })
        addView(sheet, LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(8.dp, 40.dp, 8.dp, 8.dp) }) // arriba deja libre la barra de estado
        // Arrastrar la hoja hacia abajo la cierra.
        var downY = 0f
        sheet.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> downY = e.rawY
                MotionEvent.ACTION_MOVE -> { val d = (e.rawY - downY).coerceAtLeast(0f); progress.snap(1f - d / (sheet.height + 1f)) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (e.rawY - downY > sheet.height * 0.28f) close() else progress.animateTo(1f)
            }
            true
        }
    }

    fun setBottomInset(b: Int) {
        bottomInset = b
        (sheet.layoutParams as LayoutParams).bottomMargin = b + 8.dp
        requestLayout()
    }

    fun open() {
        build()
        visibility = VISIBLE
        isOpen = true
        progress.snap(0f)
        sheet.post { progress.snap(0f); progress.animateTo(1f) }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        progress.animateTo(0f, damping = Motion.DAMPING_NONE) { visibility = GONE; backdrop.release() }
    }

    fun closeNow() {
        isOpen = false
        progress.cancel()
        visibility = GONE
        backdrop.release()
    }

    private fun fg() = Glass.onMaterial(Glass.Material.REGULAR)
    private fun fg2() = Glass.onMaterialSecondary(Glass.Material.REGULAR)

    private fun build() {
        content.removeAllViews(); head.removeAllViews()
        // Agarradera
        head.addView(View(context).apply { background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 3f.dp; setColor(fg2()) } },
            LinearLayout.LayoutParams(38.dp, 5.dp).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = 12.dp })
        // Título
        head.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "Personalizar"; textSize = 22f; setTextColor(fg()); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(context).apply {
                text = "Más ajustes"; textSize = 15f; setTextColor(0xFF0A84FF.toInt()); setPadding(8.dp, 8.dp, 8.dp, 8.dp)
                setOnClickListener { close(); host.openFullSettings() }
            })
        })
        // Vista previa en vivo
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        host.previewApps().take(4).forEach { a -> row.addView(host.makeIcon(a, 52.dp, false), LinearLayout.LayoutParams(0, 70.dp, 1f)) }
        val preview = FrameLayout(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 22f.dp; setColor(0x33000000) }
            addView(row, LayoutParams(-1, -2, Gravity.CENTER))
        }
        content.addView(preview, LinearLayout.LayoutParams(-1, 92.dp).apply { topMargin = 10.dp; bottomMargin = 14.dp })

        // Estilo
        label("Estilo")
        val classic = cfg.uiStyle == "classic"
        content.addView(Segmented(context, listOf("iOS 27", "Clásico"), if (classic) 1 else 0) { i ->
            host.switchStyle(i == 1); build()
        }, LinearLayout.LayoutParams(-1, 40.dp).apply { bottomMargin = 8.dp })
        if (classic) {
            switchRow("Cristal en dock, carpetas y cajón", cfg.classicGlass) { on -> cfg.o.put("classic_glass", on); host.applyLook() }
            switchRow("Interacción iOS (menús, edición, Spotlight)", cfg.classicIosMotion) { on -> cfg.o.put("classic_ios_motion", on); host.applyLook() }
        }
        switchRow("Desenfocar íconos detrás de los menús", cfg.blurContent) { on -> cfg.o.put("blur_content", on); host.applyLook() }

        // Modo de íconos
        label("Íconos")
        val modes = listOf("light" to "Claro", "dark" to "Oscuro", "glass" to "Cristal", "tinted" to "Tintado")
        content.addView(Segmented(context, modes.map { it.second }, modes.indexOfFirst { it.first == cfg.iconTheme }.coerceAtLeast(0)) { i ->
            cfg.o.put("icon_theme", modes[i].first); host.applyLook(); build()
        }, LinearLayout.LayoutParams(-1, 40.dp).apply { bottomMargin = 12.dp })

        if (cfg.iconTheme == "tinted") {
            label("Color del tintado")
            content.addView(HueBar(context, cfg.iconTint) { c -> cfg.o.put("icon_tint", c.toLong() and 0xFFFFFFFFL); host.applyLook() },
                LinearLayout.LayoutParams(-1, 34.dp).apply { bottomMargin = 10.dp })
            val sw = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            SWATCHES.forEach { c ->
                sw.addView(View(context).apply {
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c); setStroke(if (c == cfg.iconTint) 3.dp else 1.dp, if (c == cfg.iconTint) fg() else 0x33FFFFFF) }
                    setOnClickListener { cfg.o.put("icon_tint", c.toLong() and 0xFFFFFFFFL); host.applyLook(); build() }
                }, LinearLayout.LayoutParams(0, 30.dp, 1f).apply { setMargins(4.dp, 0, 4.dp, 0) })
            }
            content.addView(sw, LinearLayout.LayoutParams(-1, 30.dp).apply { bottomMargin = 12.dp })
        }

        // Interruptores y deslizadores
        switchRow("Íconos grandes sin nombres", !cfg.showLabelsHome) { on ->
            cfg.o.put("show_labels_home", !on)
            cfg.o.put("icon_size_pct", if (on) 112 else 100)
            host.applyLook()
        }
        sliderRow("Intensidad del cristal", ((cfg.glassIntensity - 0.4f) / 1.2f * 100).roundToInt()) { v ->
            cfg.o.put("glass_intensity", (0.4f + v / 100f * 1.2f).toDouble()); host.applyLook()
        }
        sliderRow("Tamaño de íconos", ((cfg.iconScale * 100 - 80) / 50f * 100).roundToInt()) { v ->
            cfg.o.put("icon_size_pct", (80 + v * 50 / 100)); host.applyLook()
        }

        // Fuente del cristal
        label("Fondo para el cristal")
        content.addView(TextView(context).apply { text = host.glassStatus(); textSize = 13f; setTextColor(fg2()); setPadding(2.dp, 0, 2.dp, 8.dp) })
        content.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(pill("Elegir fondo…") { host.pickGlassWallpaper() }, LinearLayout.LayoutParams(0, 42.dp, 1f).apply { marginEnd = 6.dp })
            addView(pill("Usar mi fondo actual") { host.requestWallpaperAccess() }, LinearLayout.LayoutParams(0, 42.dp, 1f).apply { marginStart = 6.dp })
        })
    }

    private fun label(t: String) = content.addView(TextView(context).apply {
        text = t.uppercase(); textSize = 12f; setTextColor(fg2()); letterSpacing = 0.04f; setPadding(2.dp, 4.dp, 2.dp, 6.dp)
    })

    private fun pill(t: String, onClick: () -> Unit) = TextView(context).apply {
        text = t; textSize = 14f; gravity = Gravity.CENTER; setTextColor(fg())
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 21f.dp; setColor(if (Glass.dark) 0x26FFFFFF else 0x14000000) }
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onClick() }
    }

    private fun switchRow(t: String, value: Boolean, onChange: (Boolean) -> Unit) {
        content.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = t; textSize = 16f; setTextColor(fg()) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Switch(context).apply { isChecked = value; setOnCheckedChangeListener { _, c -> onChange(c) } })
        }, LinearLayout.LayoutParams(-1, 46.dp))
    }

    private fun sliderRow(t: String, value: Int, onChange: (Int) -> Unit) {
        content.addView(TextView(context).apply { text = t; textSize = 16f; setTextColor(fg()); setPadding(0, 6.dp, 0, 0) })
        content.addView(SeekBar(context).apply {
            max = 100; progress = value.coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, LinearLayout.LayoutParams(-1, 40.dp))
    }

    /** Control segmentado con indicador que se desliza con resorte. */
    private class Segmented(ctx: Context, labels: List<String>, selected: Int, val onPick: (Int) -> Unit) : FrameLayout(ctx) {
        private val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        private var sel = selected
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (Glass.dark) 0x26FFFFFF else 0x14000000 }
        private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (Glass.dark) 0x4DFFFFFF else 0xFFFFFFFF.toInt()
            setShadowLayer(2f.dp, 0f, 1f.dp, 0x22000000)
        }
        private val r = RectF()
        /** Posición del indicador en unidades de segmento (resorte). */
        private val pos = Motion.Value(selected.toFloat()) { invalidate() }

        init {
            setWillNotDraw(false)
            labels.forEachIndexed { i, l ->
                row.addView(TextView(ctx).apply {
                    text = l; gravity = Gravity.CENTER; textSize = 14f; setTextColor(Glass.onMaterial(Glass.Material.REGULAR))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setOnClickListener {
                        if (i == sel) return@setOnClickListener
                        sel = i; pos.animateTo(i.toFloat()); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        postDelayed({ onPick(i) }, 140)
                    }
                }, LinearLayout.LayoutParams(0, -1, 1f))
            }
            addView(row, LayoutParams(-1, -1))
        }

        override fun dispatchDraw(c: Canvas) {
            val h = height.toFloat()
            r.set(0f, 0f, width.toFloat(), h)
            c.drawRoundRect(r, h / 2f, h / 2f, track)
            val n = row.childCount.coerceAtLeast(1)
            val seg = width / n.toFloat()
            val inset = 3f.dp
            r.set(pos.value * seg + inset, inset, (pos.value + 1) * seg - inset, h - inset)
            c.drawRoundRect(r, (h - inset * 2) / 2f, (h - inset * 2) / 2f, thumb)
            super.dispatchDraw(c)
        }
    }

    /** Barra de tono para el tintado dinámico. */
    private class HueBar(ctx: Context, initial: Int, val onPick: (Int) -> Unit) : View(ctx) {
        private val hsv = FloatArray(3).also { Color.colorToHSV(initial, it) }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f.dp; color = Color.WHITE }
        private val r = RectF()
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val colors = IntArray(13) { Color.HSVToColor(floatArrayOf(it * 30f, 0.62f, 1f)) }
            bar.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
        }
        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            r.set(h / 2f, h * 0.3f, width - h / 2f, h * 0.7f)
            c.drawRoundRect(r, h * 0.2f, h * 0.2f, bar)
            val x = r.left + hsv[0] / 360f * r.width()
            knob.color = Color.HSVToColor(floatArrayOf(hsv[0], 0.62f, 1f))
            knob.setShadowLayer(3f.dp, 0f, 1f.dp, 0x55000000)
            c.drawCircle(x, h / 2f, h * 0.42f, knob)
            c.drawCircle(x, h / 2f, h * 0.42f, ring)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            parent?.requestDisallowInterceptTouchEvent(true)
            val h = height.toFloat()
            hsv[0] = ((e.x - h / 2f) / (width - h)).coerceIn(0f, 1f) * 359f
            invalidate()
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_MOVE) onPick(Color.HSVToColor(floatArrayOf(hsv[0], 0.62f, 1f)))
            return true
        }
    }

    companion object {
        val SWATCHES = listOf(0xFF6FA8FF, 0xFFFF7A6B, 0xFFFFB35C, 0xFFFFE066, 0xFF7EE08A, 0xFF5FD6D0, 0xFFB98CFF, 0xFFFF8AC6).map { it.toInt() }
    }
}
