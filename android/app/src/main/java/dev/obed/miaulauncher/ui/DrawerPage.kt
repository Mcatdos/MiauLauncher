package dev.obed.miaulauncher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.obed.miaulauncher.AppV
import dev.obed.miaulauncher.Cfg
import dev.obed.miaulauncher.DrawerItem
import dev.obed.miaulauncher.DrawerV
import dev.obed.miaulauncher.Edits
import dev.obed.miaulauncher.GroupV
import dev.obed.miaulauncher.MiauApp
import dev.obed.miaulauncher.TabV
import dev.obed.miaulauncher.choose
import dev.obed.miaulauncher.chooseApps
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.notif.NotifStore
import dev.obed.miaulauncher.prompt
import dev.obed.miaulauncher.rounded
import dev.obed.miaulauncher.searchApps
import dev.obed.miaulauncher.sp
import dev.obed.miaulauncher.toast
import dev.obed.miaulauncher.withAlpha
import kotlin.math.abs

interface DrawerHost {
    fun launchApp(app: AppV, from: View)
    fun drawerAppMenu(anchor: View, app: AppV, tab: TabV)
    fun drawerGroupMenu(anchor: View, group: GroupV, tab: Long)
    fun openGroup(group: GroupV, tab: Long, anchor: View?)
    fun startDrag(view: View, payload: DragPayload)
    /** Cierra el cajón para poder soltar lo arrastrado en el escritorio. */
    fun dragToHome()
    /** Deslizar hacia abajo con la lista arriba (notificaciones, etc.). */
    fun pullDown()
    val allowTabSwipe: Boolean
    fun openSettings()
    fun openApkManager()
    fun showHiddenApps()
}

/**
 * Cajón de apps moderno:
 *  - Grupos como carpetas dentro de la rejilla: suelta una app sobre otra para crear uno.
 *  - Arrastra apps a las pestañas para meterlas en ese cajón.
 *  - Orden manual en vivo arrastrando (cajones personalizados siempre; el principal en «orden manual»).
 *  - Barra de destinos al arrastrar: escritorio, nuevo cajón, quitar/ocultar.
 *  - Cambio de pestaña deslizando, indicador animado y aparición escalonada.
 */
@SuppressLint("NotifyDataSetChanged", "ViewConstructor")
class DrawerPage(ctx: Context, private val host: DrawerHost) : FrameLayout(ctx) {
    private val repo = MiauApp.instance.repo
    private var cfg = Cfg.load()
    private var data = DrawerV(emptyList(), -1, false, "alphabetical", emptyList())
    private var tab = -1L
    private var query = ""
    private val rows = ArrayList<Row>()
    private var builtBottom: Boolean? = null
    var inSheet = false
    /** Uno solo para siempre: cada GlassDrawable deja avisos registrados en su vista. */
    val glass by lazy { GlassDrawable(this, Glass.Material.PAGE, 0f) }

    private sealed class Row {
        data class Item(val item: DrawerItem) : Row()
        data class Web(val q: String) : Row()
    }

    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    val search = EditText(ctx).apply {
        hint = "Buscar apps"; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_GO
        setPadding(18.dp, 10.dp, 18.dp, 10.dp); textSize = 15f
    }
    private val menuBtn = ImageButton(ctx).apply { setImageResource(android.R.drawable.ic_menu_more); background = null }
    private val searchRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(14.dp, 8.dp, 4.dp, 6.dp)
        addView(search, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(menuBtn, LinearLayout.LayoutParams(44.dp, 44.dp))
    }
    private val tabsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(10.dp, 0, 10.dp, 0) }
    private val indicator = View(ctx)
    private val tabsInner = FrameLayout(ctx).apply {
        addView(indicator, FrameLayout.LayoutParams(0, 0))
        addView(tabsRow)
    }
    private val tabsScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(tabsInner) }
    val grid = RecyclerView(ctx)
    private val layout = GridLayoutManager(ctx, 5)
    private val adapter = DrawerAdapter()
    private val badges: () -> Unit = { adapter.notifyDataSetChanged() }

    // Barra de destinos que aparece al arrastrar.
    private val dropBar = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; visibility = GONE
        setPadding(10.dp, 8.dp, 10.dp, 8.dp); elevation = 8f.dp
    }
    private val zoneHome = zone("🏠  Escritorio")
    private val zoneNewTab = zone("＋  Nuevo cajón")
    private val zoneRemove = zone("✕  Quitar")

    init {
        addView(column, LayoutParams(-1, -1))
        addView(dropBar, LayoutParams(-1, -2, Gravity.TOP))
        listOf(zoneHome, zoneNewTab, zoneRemove).forEach { dropBar.addView(it, LinearLayout.LayoutParams(0, 46.dp, 1f).apply { setMargins(4.dp, 0, 4.dp, 0) }) }
        grid.layoutManager = layout
        grid.adapter = adapter
        grid.setHasFixedSize(true)
        grid.setItemViewCacheSize(40)
        grid.clipToPadding = false
        grid.overScrollMode = OVER_SCROLL_NEVER
        grid.itemAnimator = DefaultItemAnimator().apply { moveDuration = 180 }
        layout.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(p: Int) = if (rows.getOrNull(p) is Row.Item) 1 else layout.spanCount
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty(); rebuildRows() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        search.setOnEditorActionListener { v, _, _ ->
            rows.firstNotNullOfOrNull { (it as? Row.Item)?.item as? DrawerItem.App }?.let { host.launchApp(it.app, v) }
            true
        }
        menuBtn.setOnClickListener { showMenu() }
        grid.setOnDragListener { _, e -> gridDrag(e) }
        setupZones()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); NotifStore.observe(badges) }
    override fun onDetachedFromWindow() { NotifStore.forget(badges); super.onDetachedFromWindow() }

    private var insetBottomPx = 0

    fun setInsets(top: Int, bottom: Int) {
        insetBottomPx = bottom
        column.setPadding(0, top, 0, if (cfg.searchBottom) bottom else 0)
        val pad = cfg.drawerPadding.dp.toInt()
        grid.setPadding(pad, 4.dp, pad, (if (cfg.searchBottom) 0 else bottom) + 8.dp)
    }

    val currentTab: TabV? get() = data.tabs.firstOrNull { it.id == tab }

    fun refresh() {
        cfg = Style.cfg
        // En modo superpuesto el fondo redondeado lo pone DrawerSheet.
        if (!inSheet) { if (Style.glassOn) background = glass.apply { radius = 0f; border = false } else setBackgroundColor(cfg.drawerBg) }
        layout.spanCount = cfg.drawerCols
        val text = cfg.drawerTextColor
        search.setTextColor(text); search.setHintTextColor(withAlpha(text, 0.6f))
        search.background = rounded(cfg.searchBg, 24f)
        search.typeface = Style.uiTypeface
        menuBtn.setColorFilter(text)
        searchRow.visibility = if (cfg.showSearchBar) VISIBLE else GONE
        // Orden de la columna según la posición del buscador (solo se rehace si cambió).
        if (builtBottom != cfg.searchBottom) {
            builtBottom = cfg.searchBottom
            column.removeAllViews()
            if (!cfg.searchBottom) column.addView(searchRow)
            column.addView(tabsScroll)
            column.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
            if (cfg.searchBottom) column.addView(searchRow)
        }
        data = DrawerV.load(tab)
        tab = data.tab
        renderTabs()
        rebuildRows()
    }

    fun focusSearch() {
        search.requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(search, 0)
    }

    fun clearSearch(): Boolean {
        val had = query.isNotEmpty()
        if (had) search.setText("")
        search.clearFocus()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        return had
    }

    fun scrollTop() = grid.scrollToPosition(0)

    fun atTop(y: Float) = !grid.canScrollVertically(-1) || y < grid.top + column.top
    fun atBottom() = !grid.canScrollVertically(1)

    /** Aparición escalonada de los íconos visibles al abrir el cajón. */
    fun playStagger() {
        if (!cfg.drawerStagger) return
        for (i in 0 until grid.childCount) (grid.getChildAt(i) as? AppIconView)?.popIn((i * 14L).coerceAtMost(260))
        tabsScroll.alpha = 0f; tabsScroll.animate().alpha(1f).setDuration(260).setStartDelay(80).start()
    }

    // ------------------ Pestañas ------------------

    private fun renderTabs() {
        tabsRow.removeAllViews()
        tabsScroll.visibility = if (cfg.showTabs && data.tabs.size > 1) VISIBLE else GONE
        val style = cfg.tabStyle
        for (t in data.tabs) {
            val selected = t.id == tab
            tabsRow.addView(TextView(context).apply {
                text = t.name
                textSize = 14f
                typeface = Style.uiTypeface
                setTextColor(when {
                    selected && style == "pill" -> if (luminance(cfg.tabActive) > 0.6) Color.BLACK else Color.WHITE
                    selected -> cfg.tabActive
                    else -> cfg.drawerTextColor
                })
                paint.isFakeBoldText = selected && style != "pill"
                background = if (style == "pill" && !selected) rounded(cfg.tabInactive, 16f) else null
                setPadding(16.dp, 7.dp, 16.dp, 7.dp)
                tag = t.id
                setOnClickListener { switchTab(t.id) }
                setOnLongClickListener { tabMenu(t); true }
                setOnDragListener { v, e -> tabDrag(v as TextView, t, e) }
            }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(4.dp, 2.dp, 4.dp, 6.dp) })
        }
        tabsRow.post { moveIndicator(animate = indicator.width > 0) }
    }

    private fun luminance(c: Int) = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255

    private var indicatorAnim: ValueAnimator? = null

    private fun moveIndicator(animate: Boolean) {
        val chip = (0 until tabsRow.childCount).map(tabsRow::getChildAt).firstOrNull { it.tag == tab } ?: return
        val style = cfg.tabStyle
        if (style == "text") { indicator.visibility = GONE; return }
        indicator.visibility = VISIBLE
        val lp = indicator.layoutParams as FrameLayout.LayoutParams
        val targetX = (tabsRow.paddingLeft + chip.left).toFloat()
        val targetW = chip.width
        if (style == "pill") {
            indicator.background = rounded(cfg.tabActive, 16f)
            lp.height = chip.height; lp.topMargin = chip.top
        } else {
            indicator.background = rounded(cfg.tabActive, 2f)
            lp.height = 3.dp; lp.topMargin = chip.bottom - 3.dp
        }
        if (!animate) { indicatorAnim?.cancel(); lp.width = targetW; indicator.layoutParams = lp; indicator.translationX = targetX; return }
        val startW = lp.width.coerceAtLeast(1); val startX = indicator.translationX
        indicatorAnim?.cancel()
        indicatorAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = OvershootInterpolator(0.9f)
            addUpdateListener {
                val f = it.animatedValue as Float
                lp.width = (startW + (targetW - startW) * f).toInt(); indicator.layoutParams = lp
                indicator.translationX = startX + (targetX - startX) * f
            }
            start()
        }
    }

    private fun switchTab(id: Long) {
        if (id == tab) return
        val old = data.tabs.indexOfFirst { it.id == tab }
        val new = data.tabs.indexOfFirst { it.id == id }
        val dir = if (new > old) 1 else -1
        grid.animate().translationX(-dir * 36f.dp).alpha(0f).setDuration(110).withEndAction {
            tab = id
            refresh()
            grid.translationX = dir * 36f.dp
            grid.animate().translationX(0f).alpha(1f).setDuration(200).setInterpolator(DecelerateInterpolator(1.8f)).start()
        }.start()
    }

    private fun rebuildRows() {
        rows.clear()
        if (query.isNotBlank()) {
            searchApps(query, 40).forEach { rows += Row.Item(DrawerItem.App(it)) }
            rows += Row.Web(query)
        } else data.entries.forEach { rows += Row.Item(it) }
        adapter.notifyDataSetChanged()
    }

    // ------------------ Gestos (cambiar pestaña / deslizar abajo) ------------------

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var dX = 0f
    private var dY = 0f
    private var gesture = 0 // 1 pestañas, 2 deslizar abajo
    private var vt: VelocityTracker? = null

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dX = e.x; dY = e.y; gesture = 0; vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e) }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.x - dX; val dy = e.y - dY
                if (host.allowTabSwipe && query.isBlank() && data.tabs.size > 1 && abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) { gesture = 1; return true }
                if (dy > slop * 2 && abs(dy) > abs(dx) * 1.5f && atTop(dY)) { gesture = 2; return true }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        vt?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (gesture == 1) grid.translationX = (e.x - dX) * 0.35f
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.computeCurrentVelocity(1000)
                val dx = e.x - dX; val vx = vt?.xVelocity ?: 0f
                if (gesture == 1) {
                    val i = data.tabs.indexOfFirst { it.id == tab }
                    val step = if (dx < -70.dp || vx < -800) 1 else if (dx > 70.dp || vx > 800) -1 else 0
                    val next = data.tabs.getOrNull(i + step)
                    if (step != 0 && next != null) switchTab(next.id) else grid.animate().translationX(0f).setDuration(180).start()
                } else if (gesture == 2 && e.actionMasked == MotionEvent.ACTION_UP && e.y - dY > 70.dp) host.pullDown()
                gesture = 0
            }
        }
        return true
    }

    // ------------------ Arrastrar y soltar ------------------

    private var dragToken: String? = null
    private var reordered = false
    private var mergeView: AppIconView? = null
    private var mergePos = -1
    private var dragStart: Pair<Float, Float>? = null
    private var wentHome = false

    private fun zone(label: String) = TextView(context).apply {
        text = label; gravity = Gravity.CENTER; textSize = 14f; setTextColor(Color.WHITE)
        background = rounded(0xCC2A2A30.toInt(), 16f)
    }

    private fun showDropBar(p: DragPayload) {
        val t = currentTab
        zoneRemove.text = if (t?.custom == true) "✕  Quitar del cajón" else "🙈  Ocultar"
        zoneRemove.visibility = if (p is DragPayload.FromDrawer && p.key != null) VISIBLE else GONE
        // Si el buscador está abajo (o no hay), la barra va abajo para no tapar las pestañas.
        val bottom = cfg.searchBottom || !cfg.showSearchBar
        (dropBar.layoutParams as LayoutParams).gravity = if (bottom) Gravity.BOTTOM else Gravity.TOP
        dropBar.setPadding(10.dp, if (bottom) 8.dp else column.paddingTop + 6.dp, 10.dp, if (bottom) insetBottomPx + 8.dp else 8.dp)
        dropBar.requestLayout()
        zoneNewTab.visibility = if (p.key != null) VISIBLE else GONE
        dropBar.visibility = VISIBLE
        dropBar.alpha = 0f; dropBar.translationY = -20f.dp
        dropBar.animate().alpha(1f).translationY(0f).setDuration(200).start()
    }

    private fun hideDropBar() {
        dropBar.animate().alpha(0f).setDuration(150).withEndAction { dropBar.visibility = GONE }.start()
    }

    private fun setupZones() {
        fun hover(v: View, on: Boolean) {
            v.background = rounded(if (on) cfg.accent else 0xCC2A2A30.toInt(), 16f)
            v.animate().scaleX(if (on) 1.06f else 1f).scaleY(if (on) 1.06f else 1f).setDuration(150).start()
        }
        val goHome = Runnable { host.dragToHome() }
        zoneHome.setOnDragListener { v, e ->
            when (e.action) {
                DragEvent.ACTION_DRAG_ENTERED -> { hover(v, true); postDelayed(goHome, 260) }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { hover(v, false); removeCallbacks(goHome) }
                DragEvent.ACTION_DROP -> { removeCallbacks(goHome); host.dragToHome() }
            }
            e.localState is DragPayload
        }
        zoneNewTab.setOnDragListener { v, e ->
            val key = (e.localState as? DragPayload)?.key
            when (e.action) {
                DragEvent.ACTION_DRAG_ENTERED -> hover(v, true)
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> hover(v, false)
                DragEvent.ACTION_DROP -> if (key != null) post {
                    context.prompt("Nombre del nuevo cajón", hint = "Juegos, Escuela…") { name ->
                        if (name.isNotBlank()) {
                            val r = Edits.run(Edits.addTab(name.trim(), listOf(key)))
                            r.id?.let { tab = it }; refresh()
                        }
                    }
                }
            }
            key != null
        }
        zoneRemove.setOnDragListener { v, e ->
            val p = e.localState as? DragPayload.FromDrawer
            when (e.action) {
                DragEvent.ACTION_DRAG_ENTERED -> hover(v, true)
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> hover(v, false)
                DragEvent.ACTION_DROP -> p?.key?.let { k ->
                    val t = currentTab
                    val r = if (t?.custom == true) Edits.run(Edits.removeFromTab(t.id, k)) else Edits.run(Edits.setHidden(k, true))
                    if (!r.ok) context.toast(r.error ?: "") else { refresh(); repo.notifyChanged() }
                }
            }
            p?.key != null
        }
    }

    private fun tabDrag(chip: TextView, t: TabV, e: DragEvent): Boolean {
        val key = (e.localState as? DragPayload)?.key ?: return false
        when (e.action) {
            DragEvent.ACTION_DRAG_ENTERED -> chip.animate().scaleX(1.15f).scaleY(1.15f).setDuration(160).setInterpolator(OvershootInterpolator()).start()
            DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> chip.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            DragEvent.ACTION_DROP -> {
                if (!t.custom) context.toast("«${t.name}» ya muestra todas las apps")
                else {
                    val r = Edits.run(Edits.addToTab(t.id, key))
                    context.toast(if (r.ok) "Añadida a «${t.name}» ✓" else r.error ?: "No se pudo")
                    if (t.id == tab) refresh()
                }
            }
        }
        return true
    }

    private fun clearMerge() {
        mergeView?.mergeHighlight = false
        mergeView = null; mergePos = -1
    }

    private fun gridDrag(e: DragEvent): Boolean {
        val p = e.localState as? DragPayload ?: return false
        val fromHere = (p is DragPayload.FromDrawer && p.tab == tab) || (p is DragPayload.FromGroup && p.tab == tab)
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                if (!fromHere) return false
                dragToken = (p as? DragPayload.FromDrawer)?.token
                reordered = false; dragStart = null; wentHome = false
                post { showDropBar(p) }
                return true
            }
            DragEvent.ACTION_DRAG_LOCATION -> {
                val start = dragStart ?: (e.x to e.y).also { dragStart = it }
                val moved = abs(e.x - start.first) + abs(e.y - start.second)
                // Cajón sin orden manual: al moverse se va directo al escritorio (como antes).
                if (!data.reorderable && p is DragPayload.FromDrawer && moved > 48.dp && query.isBlank()) {
                    if (!wentHome) { wentHome = true; host.dragToHome() }
                    return true
                }
                autoScroll(e.y)
                val child = grid.findChildViewUnder(e.x, e.y)
                val pos = child?.let { grid.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION
                val row = rows.getOrNull(pos) as? Row.Item
                if (child !is AppIconView || row == null || row.item.token == dragToken) { clearMerge(); return true }
                val fx = (e.x - child.left) / child.width
                val fy = (e.y - child.top) / child.height
                val center = fx in 0.22f..0.78f && fy in 0.08f..0.62f
                if (center && p.key != null) {
                    if (mergeView !== child) { clearMerge(); mergeView = child; mergePos = pos; child.mergeHighlight = true }
                } else {
                    clearMerge()
                    val tok = dragToken
                    if (tok != null && data.reorderable && query.isBlank()) {
                        val from = rows.indexOfFirst { (it as? Row.Item)?.item?.token == tok }
                        if (from >= 0 && from != pos) {
                            rows.add(pos, rows.removeAt(from))
                            adapter.notifyItemMoved(from, pos)
                            reordered = true
                        }
                    }
                }
            }
            DragEvent.ACTION_DROP -> {
                val key = p.key
                val target = (rows.getOrNull(mergePos) as? Row.Item)?.item
                clearMerge()
                if (target != null && key != null) merge(target, key, p)
                else if (reordered && dragToken != null) commitMove(dragToken!!)
                else if (p is DragPayload.FromGroup) {
                    Edits.run(Edits.removeFromGroup(tab, p.groupId, p.key))
                    refresh()
                }
                reordered = false
                return true
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                clearMerge(); hideDropBar()
                if (reordered) { reordered = false; refresh() } // se soltó fuera: volver al orden guardado
                dragToken = null
            }
        }
        return true
    }

    private fun autoScroll(y: Float) {
        val edge = 72.dp
        if (y < edge) grid.scrollBy(0, -18.dp) else if (y > grid.height - edge) grid.scrollBy(0, 18.dp)
    }

    private fun commitMove(token: String) {
        val idx = rows.filterIsInstance<Row.Item>().indexOfFirst { it.item.token == token }
        if (idx >= 0) Edits.run(Edits.moveInDrawer(tab, token, idx))
        refresh()
    }

    private fun merge(target: DrawerItem, key: String, p: DragPayload) {
        if (p is DragPayload.FromGroup) {
            if (target is DrawerItem.Group && target.g.id == p.groupId) return
            Edits.run(Edits.removeFromGroup(tab, p.groupId, key))
        }
        when (target) {
            is DrawerItem.Group -> Edits.run(Edits.addToGroup(tab, target.g.id, key))
            is DrawerItem.App -> {
                if (target.app.key == key) return
                val r = Edits.run(Edits.addGroup(tab, "Nuevo grupo", listOf(target.app.key, key)))
                if (!r.ok) { context.toast(r.error ?: "No se pudo agrupar"); return }
                refresh()
                // Abre el grupo recién creado para ponerle nombre.
                val gid = r.id
                grid.post {
                    val i = rows.indexOfFirst { ((it as? Row.Item)?.item as? DrawerItem.Group)?.g?.id == gid }
                    val g = ((rows.getOrNull(i) as? Row.Item)?.item as? DrawerItem.Group)?.g ?: return@post
                    host.openGroup(g, tab, grid.findViewHolderForAdapterPosition(i)?.itemView)
                }
                return
            }
        }
        refresh()
    }

    // ------------------ Menús ------------------

    private fun showMenu() {
        val t = currentTab
        val opts = listOf("Ordenar: A-Z", "Ordenar: más usadas", "Ordenar: recientes", "Ordenar: manual (arrastrar)",
            "Nuevo grupo", "Nuevo cajón", "Apps ocultas", "Gestor de APKs", "Ajustes")
        context.choose(t?.name ?: "Cajón", opts) { i ->
            when (i) {
                0 -> sort("alphabetical"); 1 -> sort("most_used"); 2 -> sort("recent")
                3 -> { sort("custom"); context.toast("Mantén presionada una app y arrástrala para ordenarla") }
                4 -> newGroup()
                5 -> context.prompt("Nombre del cajón", hint = "Juegos, Trabajo…") { name ->
                    if (name.isNotBlank()) context.chooseApps("Apps del cajón «$name»", repo.allApps(), emptySet()) { apps ->
                        val r = Edits.run(Edits.addTab(name.trim(), apps)); r.id?.let { tab = it }; refresh()
                    }
                }
                6 -> host.showHiddenApps()
                7 -> host.openApkManager()
                8 -> host.openSettings()
            }
        }
    }

    private fun sort(s: String) { Edits.run(Edits.setSort(tab, s)); refresh() }

    private fun newGroup() = context.prompt("Nombre del grupo", hint = "Redes, Fotos…") { name ->
        if (name.isBlank()) return@prompt
        val pool = if (data.custom) data.entries.mapNotNull { (it as? DrawerItem.App)?.app } else repo.allApps()
        context.chooseApps("Apps del grupo «$name»", pool, emptySet()) { apps ->
            if (apps.isNotEmpty()) { Edits.run(Edits.addGroup(tab, name.trim(), apps)); refresh() }
        }
    }

    private fun tabMenu(t: TabV) {
        val opts = mutableListOf("Renombrar")
        if (t.custom) opts += "Elegir apps"
        opts += "Eliminar cajón"
        context.choose(t.name, opts) { i ->
            when (opts[i]) {
                "Renombrar" -> context.prompt("Renombrar cajón", t.name) { Edits.run(Edits.renameTab(t.id, it.trim())); refresh() }
                "Elegir apps" -> {
                    val current = DrawerV.load(t.id).entries.flatMap { e -> when (e) { is DrawerItem.App -> listOf(e.app.key); is DrawerItem.Group -> e.g.apps.map { it.key } } }
                    context.chooseApps("Apps de «${t.name}»", repo.allApps(), current.toSet()) { Edits.run(Edits.setTabApps(t.id, it)); refresh() }
                }
                "Eliminar cajón" -> {
                    val r = Edits.run(Edits.removeTab(t.id))
                    if (!r.ok) context.toast(r.error ?: "No se pudo") else { tab = -1; refresh() }
                }
            }
        }
    }

    // ------------------ Adaptador ------------------

    private inner class VH(v: View) : RecyclerView.ViewHolder(v)

    private inner class DrawerAdapter : RecyclerView.Adapter<VH>() {
        override fun getItemCount() = rows.size
        override fun getItemViewType(p: Int) = if (rows[p] is Row.Item) 0 else 1

        private fun cellHeight(): Int {
            val label = if (cfg.showLabelsDrawer) cfg.labelSizeSp.sp * 1.8f else 0f
            return (54.dp * cfg.drawerIconScale + label + 14.dp + cfg.drawerRowSpacing.dp).toInt()
        }

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): VH = when (type) {
            0 -> VH(AppIconView(context).apply { layoutParams = RecyclerView.LayoutParams(-1, cellHeight()) })
            else -> VH(TextView(context).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                setPadding(16.dp, 16.dp, 16.dp, 16.dp); textSize = 14f
            })
        }

        override fun onBindViewHolder(h: VH, p: Int) {
            when (val r = rows[p]) {
                is Row.Item -> (h.itemView as AppIconView).apply {
                    layoutParams.height = cellHeight()
                    showLabel = cfg.showLabelsDrawer
                    iconScale = cfg.drawerIconScale
                    setLabelStyle(cfg.labelSizeSp.sp, cfg.drawerLabelColor, false)
                    fileBadge = null; mergeHighlight = false; alpha = 1f; scaleX = 1f; scaleY = 1f
                    when (val it = r.item) {
                        is DrawerItem.App -> {
                            val a = it.app
                            icon = repo.icon(a); iconKey = IconRenderer.keyOf(a); folderIcons = null
                            label = a.label; locked = a.locked
                            badgeCount = if (cfg.showBadges) NotifStore.counts[a.pkg] ?: 0 else 0
                            setOnClickListener { v -> host.launchApp(a, v) }
                            setOnLongClickListener { v ->
                                currentTab?.let { t -> host.drawerAppMenu(v, a, t) }
                                // Clásico: se levanta al instante; con interacción iOS, al mover el dedo.
                                if (!Style.iosMotion) host.startDrag(v, DragPayload.FromDrawer(a.key, tab))
                                true
                            }
                            onLiftDrag = { v -> host.startDrag(v, DragPayload.FromDrawer(a.key, tab)) }
                        }
                        is DrawerItem.Group -> {
                            val g = it.g
                            icon = null; folderIcons = g.apps.take(9).map { a -> IconRenderer.keyOf(a) to repo.icon(a) }
                            folderTint = g.color
                            label = g.name; locked = false; badgeCount = 0
                            setOnClickListener { v -> host.openGroup(g, tab, v) }
                            setOnLongClickListener { v ->
                                host.drawerGroupMenu(v, g, tab)
                                if (!Style.iosMotion) host.startDrag(v, DragPayload.FromDrawer(it.token, tab))
                                true
                            }
                            onLiftDrag = { v -> host.startDrag(v, DragPayload.FromDrawer(it.token, tab)) }
                        }
                    }
                }
                is Row.Web -> (h.itemView as TextView).apply {
                    text = "🔎  Buscar «${r.q}» en la web"
                    setTextColor(cfg.drawerTextColor); typeface = Style.uiTypeface
                    setOnClickListener {
                        runCatching { context.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, r.q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { context.toast("No hay navegador para buscar") }
                    }
                }
            }
        }
    }
}
