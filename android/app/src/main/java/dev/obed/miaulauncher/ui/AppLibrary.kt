package dev.obed.miaulauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.obed.miaulauncher.AppV
import dev.obed.miaulauncher.LibCategory
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.searchApps
import java.text.Normalizer

interface LibraryHost {
    fun launchApp(app: AppV, from: View)
    fun libraryAppMenu(anchor: View, app: AppV)
    fun openCategory(cat: LibCategory, anchor: View)
    fun categoryMenu(anchor: View, cat: LibCategory)
    /** Levantar una app de la Biblioteca para soltarla en el escritorio. */
    fun startLibraryDrag(view: View, app: AppV)
    fun libraryMenu(anchor: View)
    fun makeIcon(app: AppV, sizePx: Int, label: Boolean): AppIconView
    /** Calcula categorías y lista en segundo plano y entrega el resultado en el hilo principal. */
    fun loadLibrary(done: (List<LibCategory>, List<AppV>) -> Unit)
}

/**
 * Biblioteca de apps (última página a la derecha): reemplaza al cajón vertical.
 *  - Carpetas cuadradas de cristal por categoría: 3 íconos grandes que abren la app y un mini-grid de
 *    4 que abre la categoría completa.
 *  - Arriba, buscador; al tocarlo (o al tirar hacia abajo) aparece la lista alfabética con índice A–Z.
 *  - El fondo es el propio fondo de pantalla desenfocado, siempre alineado con la pantalla.
 */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged", "ClickableViewAccessibility")
class AppLibraryPage(ctx: Context, private val host: LibraryHost) : FrameLayout(ctx) {
    private val bg = GlassDrawable(this, Glass.Material.PAGE, radius = 0f).apply { border = false }

    // ---- vista de carpetas
    private val tilesLayer = FrameLayout(ctx)
    private val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val searchPill = GlassFrame(ctx, Glass.Material.CHROME, -1f)
    private val moreBtn = GlassFrame(ctx, Glass.Material.CHROME, -1f)
    private val tilesScroll = PullScrollView(ctx)
    private val tilesCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    // ---- lista alfabética
    private val listLayer = FrameLayout(ctx)
    private val listField = EditText(ctx)
    private val listBar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val recycler = RecyclerView(ctx)
    private val index = IndexBar(ctx)
    private val adapter = ListAdapter()
    private var listMode = false
    private var insetTop = 0
    private var insetBottom = 0
    private var dirty = true

    init {
        background = bg
        clipChildren = false

        // Cabecera: buscador + menú.
        searchPill.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.SEARCH, 0xCCFFFFFF.toInt(), 0.1f)) }, LinearLayout.LayoutParams(18.dp, 18.dp))
            addView(TextView(ctx).apply {
                text = "Biblioteca de apps"; textSize = 16f; setTextColor(0xCCFFFFFF.toInt()); setPadding(8.dp, 0, 0, 0)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            })
        }, LayoutParams(-1, -1))
        searchPill.setOnClickListener { enterList(focus = true) }
        moreBtn.addView(ImageView(ctx).apply {
            setImageDrawable(Glyph(Glyph.Kind.MORE, Color.WHITE, 0.1f)); setPadding(11.dp, 11.dp, 11.dp, 11.dp)
        }, LayoutParams(-1, -1))
        moreBtn.setOnClickListener { host.libraryMenu(moreBtn) }
        header.addView(searchPill, LinearLayout.LayoutParams(0, 44.dp, 1f))
        header.addView(moreBtn, LinearLayout.LayoutParams(44.dp, 44.dp).apply { marginStart = 10.dp })

        tilesScroll.apply {
            isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; clipToPadding = false
            addView(tilesCol, LayoutParams(-1, -2))
            onPull = { enterList(focus = false) }
        }
        tilesLayer.addView(tilesScroll, LayoutParams(-1, -1))
        tilesLayer.addView(header, LayoutParams(-1, 44.dp).apply { setMargins(20.dp, 0, 20.dp, 0) })
        addView(tilesLayer, LayoutParams(-1, -1))

        // Lista
        val field = GlassFrame(ctx, Glass.Material.CHROME, -1f)
        listField.apply {
            hint = "Biblioteca de apps"; setHintTextColor(0x99FFFFFF.toInt()); setTextColor(Color.WHITE); textSize = 16f
            background = null; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(6.dp, 0, 6.dp, 0)
        }
        field.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(14.dp, 0, 10.dp, 0)
            addView(ImageView(ctx).apply { setImageDrawable(Glyph(Glyph.Kind.SEARCH, 0xCCFFFFFF.toInt(), 0.1f)) }, LinearLayout.LayoutParams(18.dp, 18.dp))
            addView(listField, LinearLayout.LayoutParams(0, -1, 1f))
        }, LayoutParams(-1, -1))
        val cancel = TextView(ctx).apply {
            text = "Cancelar"; textSize = 16f; setTextColor(Color.WHITE); setPadding(14.dp, 10.dp, 4.dp, 10.dp)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setOnClickListener { exitList() }
        }
        listBar.addView(field, LinearLayout.LayoutParams(0, 44.dp, 1f))
        listBar.addView(cancel)
        recycler.apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = this@AppLibraryPage.adapter
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
        }
        listLayer.addView(recycler, LayoutParams(-1, -1))
        listLayer.addView(listBar, LayoutParams(-1, 44.dp).apply { setMargins(20.dp, 0, 20.dp, 0) })
        listLayer.addView(index, LayoutParams(26.dp, -1, Gravity.END))
        listLayer.visibility = GONE
        addView(listLayer, LayoutParams(-1, -1))

        index.onPick = { letter -> adapter.positionOf(letter)?.let { (recycler.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(it, 0) } }
        listField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = adapter.filter(s?.toString().orEmpty())
        })
        listField.setOnEditorActionListener { v, _, _ ->
            adapter.firstApp()?.let { host.launchApp(it, v) }
            true
        }
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) hideKeyboard()
            }
        })
    }

    fun setInsets(top: Int, bottom: Int) {
        insetTop = top; insetBottom = bottom
        (header.layoutParams as LayoutParams).topMargin = top + 10.dp
        (listBar.layoutParams as LayoutParams).topMargin = top + 10.dp
        tilesScroll.setPadding(0, top + 10.dp + 44.dp + 18.dp, 0, bottom + 24.dp)
        recycler.setPadding(0, top + 10.dp + 44.dp + 12.dp, 28.dp, bottom + 24.dp)
        (index.layoutParams as LayoutParams).apply { topMargin = top + 72.dp; bottomMargin = bottom + 24.dp }
        requestLayout()
    }

    /** true cuando la Biblioteca está a la vista o a punto de estarlo. */
    var nearby = false
        set(v) { field = v; if (v) ensureFresh() }
    private var loading = false

    /** Marca los datos como viejos; se recalculan cuando la Biblioteca vaya a verse (nunca durante una edición). */
    fun refresh() {
        dirty = true
        if (nearby) ensureFresh()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w != ow) { dirty = true; post { ensureFresh() } }
    }

    fun ensureFresh() {
        if (!dirty || loading || width == 0) return
        dirty = false
        loading = true
        host.loadLibrary { cats, apps ->
            loading = false
            rebuild(cats, apps)
            if (dirty && nearby) ensureFresh()
        }
    }

    private fun rebuild(cats: List<LibCategory>, apps: List<AppV>) {
        if (width == 0) { dirty = true; return }
        tilesCol.removeAllViews()
        val side = 20.dp; val gap = 20.dp
        val t = (width - side * 2 - gap) / 2
        cats.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(side, 0, side, 0) }
            pair.forEachIndexed { i, c ->
                row.addView(tile(c, t), LinearLayout.LayoutParams(t, -2).apply { if (i == 1) marginStart = gap })
            }
            tilesCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 14.dp })
        }
        adapter.setApps(apps)
        if (listMode) adapter.filter(listField.text.toString())
    }

    private fun tile(cat: LibCategory, size: Int): View {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; clipChildren = false }
        val g = GlassFrame(context, Glass.Material.THIN, size * 0.2f)
        cat.color?.let { g.foreground = android.graphics.drawable.ColorDrawable((it and 0x00FFFFFF) or 0x2E000000) }
        val pad = (size * 0.09f).toInt()
        val q = (size - pad * 3) / 2
        val bigCount = if (cat.apps.size <= 4) cat.apps.size else 3
        cat.apps.take(bigCount).forEachIndexed { i, a ->
            val v = host.makeIcon(a, (q * 0.98f).toInt(), false).apply {
                setOnClickListener { host.launchApp(a, this) }
                setOnLongClickListener { host.libraryAppMenu(this, a); true }
                onLiftDrag = { host.startLibraryDrag(it, a) }
            }
            g.addView(v, LayoutParams(q, q).apply { leftMargin = pad + (i % 2) * (q + pad); topMargin = pad + (i / 2) * (q + pad) })
        }
        if (cat.apps.size > 4) {
            val mini = MiniGrid(context, cat.apps.drop(3).take(4)).apply { setOnClickListener { host.openCategory(cat, g) } }
            g.addView(mini, LayoutParams(q, q).apply { leftMargin = pad * 2 + q; topMargin = pad * 2 + q })
        }
        g.setOnClickListener { host.openCategory(cat, g) }
        g.setOnLongClickListener { host.categoryMenu(g, cat); true }
        box.addView(g, LinearLayout.LayoutParams(size, size))
        box.addView(TextView(context).apply {
            text = cat.name; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setShadowLayer(3f.dp, 0f, 0.5f.dp, 0x66000000)
            setPadding(4.dp, 7.dp, 4.dp, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        return box
    }

    // ------------------------------------------------------------ modos

    fun enterList(focus: Boolean) {
        if (listMode) return
        listMode = true
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        adapter.filter("")
        listLayer.visibility = VISIBLE
        listLayer.alpha = 0f; listLayer.translationY = 36f.dp
        Motion.fade(listLayer, 1f); Motion.spring(listLayer, DynamicAnimation.TRANSLATION_Y, 0f)
        Motion.fade(tilesLayer, 0f) { tilesLayer.visibility = INVISIBLE }
        Motion.scale(tilesLayer, 0.94f)
        if (focus) {
            listField.requestFocus()
            post { context.getSystemService(InputMethodManager::class.java).showSoftInput(listField, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    fun exitList() {
        if (!listMode) return
        listMode = false
        hideKeyboard()
        listField.setText("")
        tilesLayer.visibility = VISIBLE
        Motion.fade(tilesLayer, 1f); Motion.scale(tilesLayer, 1f)
        Motion.spring(listLayer, DynamicAnimation.TRANSLATION_Y, 36f.dp)
        Motion.fade(listLayer, 0f) { listLayer.visibility = GONE }
    }

    /** Atrás: sale de la lista. Devuelve true si consumió el gesto. */
    fun back(): Boolean { if (listMode) { exitList(); return true }; return false }

    fun scrollTop() { tilesScroll.scrollTo(0, 0) }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        listField.clearFocus()
    }

    // ------------------------------------------------------------ piezas

    /** Mini-rejilla 2×2 de la esquina de cada carpeta de la Biblioteca. */
    private class MiniGrid(ctx: Context, val apps: List<AppV>) : View(ctx) {
        private val repo = dev.obed.miaulauncher.MiauApp.instance.repo
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        override fun onDraw(c: Canvas) {
            val gap = width * 0.1f
            val s = ((width - gap) / 2f).toInt()
            apps.take(4).forEachIndexed { i, a ->
                val b = IconRenderer.iconAsync(IconRenderer.keyOf(a), repo.icon(a), s, this) ?: return@forEachIndexed
                c.drawBitmap(b, (i % 2) * (s + gap), (i / 2) * (s + gap), p)
            }
        }
        override fun setPressed(pressed: Boolean) {
            if (pressed == isPressed) return
            super.setPressed(pressed)
            Motion.scale(this, if (pressed) 0.9f else 1f, if (pressed) Motion.STIFFNESS_TOUCH else Motion.STIFFNESS)
        }
    }

    /** ScrollView que avisa al tirar hacia abajo estando arriba del todo. */
    private class PullScrollView(ctx: Context) : ScrollView(ctx) {
        var onPull: (() -> Unit)? = null
        private var downY = 0f
        private var atTop = false
        private var fired = false
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = e.y; atTop = scrollY == 0; fired = false }
                MotionEvent.ACTION_MOVE -> if (atTop && !fired && scrollY == 0 && e.y - downY > 90.dp) { fired = true; onPull?.invoke() }
            }
            return super.dispatchTouchEvent(e)
        }
    }

    /** Índice A–Z a la derecha de la lista (deslizar el dedo salta de letra en letra). */
    private class IndexBar(ctx: Context) : View(ctx) {
        val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#".map { it.toString() }
        var onPick: ((String) -> Unit)? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6FFFFFF.toInt(); textAlign = Paint.Align.CENTER; textSize = 10.5f.dp
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private var last = ""
        override fun onDraw(c: Canvas) {
            val step = height / letters.size.toFloat()
            letters.forEachIndexed { i, l -> c.drawText(l, width / 2f, step * i + step * 0.72f, p) }
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            parent?.requestDisallowInterceptTouchEvent(true)
            val i = (e.y / height * letters.size).toInt().coerceIn(0, letters.size - 1)
            val l = letters[i]
            if (l != last) { last = l; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onPick?.invoke(l) }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) last = ""
            return true
        }
    }

    private companion object { val MARKS = Regex("\\p{M}") }

    private sealed class Entry {
        data class Header(val letter: String) : Entry()
        data class App(val app: AppV) : Entry()
    }

    private inner class ListAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var all: List<AppV> = emptyList()
        private var items: List<Entry> = emptyList()

        /** Los íconos se reutilizan entre filas: crear uno por fila en cada desplazamiento daba tirones. */
        private val icons = HashMap<String, AppIconView>()

        fun setApps(a: List<AppV>) { all = a; icons.clear() }

        fun filter(q: String) {
            items = if (q.isBlank()) {
                val out = ArrayList<Entry>()
                var cur = ""
                for (a in all) {
                    val l = letterOf(a.label)
                    if (l != cur) { cur = l; out += Entry.Header(l) }
                    out += Entry.App(a)
                }
                out
            } else searchApps(q, 40).map { Entry.App(it) }
            notifyDataSetChanged()
            index.visibility = if (q.isBlank()) VISIBLE else GONE
        }

        fun firstApp() = items.firstNotNullOfOrNull { (it as? Entry.App)?.app }

        fun positionOf(letter: String): Int? {
            val idx = items.indexOfFirst { it is Entry.Header && it.letter >= letter && !(letter != "#" && it.letter == "#") }
            return if (idx >= 0) idx else items.indexOfLast { it is Entry.Header }.takeIf { it >= 0 }
        }

        private fun letterOf(s: String): String {
            val n = Normalizer.normalize(s.trim(), Normalizer.Form.NFD).replace(MARKS, "")
            val c = n.firstOrNull()?.uppercaseChar() ?: '#'
            return if (c in 'A'..'Z') c.toString() else "#"
        }

        override fun getItemViewType(position: Int) = if (items[position] is Entry.Header) 0 else 1
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val v: View = if (viewType == 0) TextView(parent.context).apply {
                textSize = 15f; setTextColor(0xB3FFFFFF.toInt()); setPadding(24.dp, 14.dp, 0, 4.dp)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                layoutParams = RecyclerView.LayoutParams(-1, -2)
            } else LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(16.dp, 4.dp, 8.dp, 4.dp)
                layoutParams = RecyclerView.LayoutParams(-1, 58.dp)
                addView(FrameLayout(parent.context), LinearLayout.LayoutParams(50.dp, 50.dp))
                addView(TextView(parent.context).apply {
                    textSize = 17f; setTextColor(Color.WHITE); setPadding(14.dp, 0, 0, 0); maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END; typeface = Style.uiTypeface
                }, LinearLayout.LayoutParams(0, -2, 1f))
                background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(0x1AFFFFFF))
                }
            }
            return object : RecyclerView.ViewHolder(v) {}
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            when (val e = items[position]) {
                is Entry.Header -> (h.itemView as TextView).text = e.letter
                is Entry.App -> {
                    val row = h.itemView as LinearLayout
                    val holder = row.getChildAt(0) as FrameLayout
                    holder.removeAllViews()
                    val icon = icons.getOrPut(e.app.key) { host.makeIcon(e.app, 42.dp, false) }.apply {
                        (this.parent as? ViewGroup)?.removeView(this)
                        setOnClickListener { host.launchApp(e.app, this) }
                        setOnLongClickListener { host.libraryAppMenu(this, e.app); true }
                        onLiftDrag = { host.startLibraryDrag(it, e.app) }
                    }
                    holder.addView(icon, LayoutParams(-1, -1))
                    (row.getChildAt(1) as TextView).text = e.app.label
                    row.setOnClickListener { host.launchApp(e.app, icon) }
                    row.setOnLongClickListener { host.libraryAppMenu(icon, e.app); true }
                }
            }
        }
    }
}
