package dev.obed.miaulauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import dev.obed.miaulauncher.AppV
import dev.obed.miaulauncher.dp
import kotlin.math.max

interface SpotlightHost {
    fun suggestions(): List<AppV>
    fun search(q: String): List<AppV>
    fun makeIcon(app: AppV, sizePx: Int, label: Boolean): AppIconView
    fun launch(app: AppV, from: View)
    fun appMenu(anchor: View, app: AppV)
    fun webSearch(q: String)
}

/**
 * Spotlight espacial: al deslizar hacia abajo en el escritorio el fondo se desenfoca siguiendo al dedo
 * y aparece una barra de búsqueda flotante que se acomoda justo encima del teclado, con sugerencias
 * de apps en tarjetas de cristal.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Spotlight(ctx: Context, private val host: SpotlightHost, private val backdrop: Backdrop) : FrameLayout(ctx) {
    private val stack = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val suggestCard = GlassFrame(ctx, Glass.Material.THIN, 26f.dp)
    private val suggestRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private val resultsCard = GlassFrame(ctx, Glass.Material.THIN, 22f.dp)
    private val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val bar = GlassFrame(ctx, Glass.Material.CHROME, -1f)
    private val field = EditText(ctx)
    private val clear = ImageView(ctx)
    private var navBottom = 0
    private var imeBottom = 0
    private var shown = false
    private var lastQuery = ""

    private val progress = Motion.Value(0f) { p -> apply(p) }
    val isShowing get() = shown || progress.value > 0.01f

    init {
        visibility = GONE
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN && shown) close(); shown }

        // Sugerencias
        val sTitle = TextView(ctx).apply {
            text = "Sugerencias de apps"; textSize = 13f; setTextColor(0xCCFFFFFF.toInt())
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(18.dp, 12.dp, 18.dp, 2.dp)
        }
        suggestCard.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(sTitle)
            addView(suggestRow, LinearLayout.LayoutParams(-1, -2).apply { setMargins(6.dp, 0, 6.dp, 8.dp) })
        })
        resultsCard.addView(results)
        resultsCard.visibility = GONE

        // Barra
        val searchIcon = ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.SEARCH, 0xD9FFFFFF.toInt(), 0.1f)) }
        field.apply {
            hint = "Buscar"; setHintTextColor(0x99FFFFFF.toInt()); setTextColor(Color.WHITE); textSize = 17f
            background = null; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(8.dp, 0, 8.dp, 0)
        }
        clear.apply {
            setImageDrawable(Glyph(Glyph.Kind.CLOSE, 0xB3FFFFFF.toInt(), 0.1f)); setPadding(10.dp, 10.dp, 10.dp, 10.dp)
            visibility = INVISIBLE; setOnClickListener { field.setText("") }
        }
        bar.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(16.dp, 0, 6.dp, 0)
            addView(searchIcon, LinearLayout.LayoutParams(20.dp, 20.dp))
            addView(field, LinearLayout.LayoutParams(0, -1, 1f))
            addView(clear, LinearLayout.LayoutParams(40.dp, 40.dp))
        }, LayoutParams(-1, -1))

        // Las tarjetas consumen sus toques (tocar fuera de ellas cierra Spotlight).
        suggestCard.isClickable = true; resultsCard.isClickable = true
        bar.setOnClickListener { field.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
        stack.addView(resultsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10.dp })
        stack.addView(suggestCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10.dp })
        stack.addView(bar, LinearLayout.LayoutParams(-1, 50.dp))
        addView(stack, LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(12.dp, 0, 12.dp, 12.dp) })

        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = query(s?.toString().orEmpty())
        })
        field.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_UP)) {
                val q = field.text.toString().trim()
                val first = if (q.isEmpty()) null else host.search(q).firstOrNull()
                when {
                    first != null -> { host.launch(first, field); close() }
                    q.isNotEmpty() -> { host.webSearch(q); close() }
                }
                true
            } else false
        }

        // La barra sigue al teclado cuadro a cuadro.
        ViewCompat.setWindowInsetsAnimationCallback(this, object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            override fun onProgress(insets: WindowInsetsCompat, running: MutableList<WindowInsetsAnimationCompat>): WindowInsetsCompat {
                imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                placeForKeyboard()
                return insets
            }
        })
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, ins ->
            navBottom = ins.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            imeBottom = ins.getInsets(WindowInsetsCompat.Type.ime()).bottom
            placeForKeyboard()
            ins
        }
    }

    private fun placeForKeyboard() {
        val lift = max(imeBottom, navBottom).toFloat()
        stack.translationY = -lift + offscreen()
    }

    private var hiddenOffset = 0f
    private fun offscreen() = hiddenOffset

    private fun apply(p: Float) {
        backdrop.focus(p.coerceIn(0f, 1f))
        val q = p.coerceIn(0f, 1.2f)
        // La barra emerge desde abajo siguiendo al dedo.
        hiddenOffset = (1f - q.coerceAtMost(1f)) * 120.dp
        placeForKeyboard()
        stack.alpha = (q * 1.6f).coerceAtMost(1f)
        val s = 0.94f + 0.06f * q.coerceAtMost(1f)
        stack.scaleX = s; stack.scaleY = s
        suggestCard.alpha = ((q - 0.3f) / 0.7f).coerceIn(0f, 1f)
        if (p <= 0.001f && !shown) visibility = GONE
    }

    private fun fillSuggestions() {
        suggestRow.removeAllViews()
        val apps = host.suggestions().take(4)
        val size = 54.dp
        apps.forEach { a ->
            val v = host.makeIcon(a, size, true).apply {
                setOnClickListener { host.launch(a, this); close() }
                setOnLongClickListener { host.appMenu(this, a); true }
            }
            suggestRow.addView(v, LinearLayout.LayoutParams(0, 86.dp, 1f))
        }
        repeat(4 - apps.size) { suggestRow.addView(View(context), LinearLayout.LayoutParams(0, 86.dp, 1f)) }
        suggestCard.visibility = if (apps.isEmpty()) GONE else VISIBLE
    }

    private fun query(q: String) {
        lastQuery = q
        clear.visibility = if (q.isEmpty()) INVISIBLE else VISIBLE
        results.removeAllViews()
        if (q.isBlank()) { resultsCard.visibility = GONE; return }
        val found = host.search(q).take(6)
        found.forEachIndexed { i, a ->
            if (i > 0) results.addView(View(context).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = 64.dp })
            results.addView(resultRow(a))
        }
        if (found.isNotEmpty()) results.addView(View(context).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(-1, 1))
        results.addView(webRow(q))
        if (resultsCard.visibility != VISIBLE) {
            resultsCard.visibility = VISIBLE
            resultsCard.alpha = 0f; resultsCard.translationY = 24f.dp
            Motion.fade(resultsCard, 1f); Motion.spring(resultsCard, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f)
        }
    }

    private fun pressable() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x1FFFFFFF))
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    private fun resultRow(a: AppV): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(12.dp, 6.dp, 14.dp, 6.dp); background = pressable()
        val icon = host.makeIcon(a, 40.dp, false)
        addView(icon, LinearLayout.LayoutParams(48.dp, 48.dp))
        addView(TextView(context).apply {
            text = a.label; textSize = 16f; setTextColor(Color.WHITE); typeface = Style.uiTypeface; setPadding(10.dp, 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ImageView(context).apply { setImageDrawable(Glyph(Glyph.Kind.CHEVRON, 0x66FFFFFF, 0.1f)) }, LinearLayout.LayoutParams(14.dp, 14.dp))
        setOnClickListener { host.launch(a, icon); close() }
        setOnLongClickListener { host.appMenu(icon, a); true }
    }

    private fun webRow(q: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(22.dp, 12.dp, 14.dp, 12.dp); background = pressable()
        addView(ImageView(context).apply { setImageDrawable(Glyph(Glyph.Kind.GLOBE, 0xE6FFFFFF.toInt(), 0.08f)) }, LinearLayout.LayoutParams(26.dp, 26.dp))
        addView(TextView(context).apply {
            text = "Buscar «$q» en la web"; textSize = 15f; setTextColor(0xE6FFFFFF.toInt()); typeface = Style.uiTypeface; setPadding(18.dp, 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        setOnClickListener { host.webSearch(q); close() }
    }

    // ------------------------------------------------------------ API para el gesto

    /** El dedo arrastra: [p] = fracción del recorrido (0..1+). */
    fun drag(p: Float) {
        if (visibility != VISIBLE) { visibility = VISIBLE; fillSuggestions(); query("") }
        progress.snap(p.coerceAtLeast(0f))
    }

    fun release(velocityFraction: Float) {
        if (progress.value > 0.38f || velocityFraction > 1.4f) open() else close()
    }

    fun open() {
        if (visibility != VISIBLE) { visibility = VISIBLE; fillSuggestions(); query("") }
        shown = true
        progress.animateTo(1f)
        field.requestFocus()
        post { context.getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT) }
    }

    fun close() {
        if (!shown && progress.value <= 0.001f) return
        shown = false
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        field.clearFocus()
        progress.animateTo(0f, damping = Motion.DAMPING_NONE) {
            visibility = GONE
            backdrop.release()
            if (field.text.isNotEmpty()) field.setText("")
        }
    }

    fun closeNow() {
        shown = false
        progress.cancel()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        field.clearFocus()
        visibility = GONE
        backdrop.release()
        if (field.text.isNotEmpty()) field.setText("")
    }
}
