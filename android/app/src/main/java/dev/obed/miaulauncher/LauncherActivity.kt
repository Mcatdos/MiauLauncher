package dev.obed.miaulauncher

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.SearchManager
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Point
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.drawToBitmap
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.fragment.app.FragmentActivity
import dev.obed.miaulauncher.apk.ApkManagerActivity
import dev.obed.miaulauncher.home.HomeBridges
import dev.obed.miaulauncher.lock.AppLock
import dev.obed.miaulauncher.lock.MiauAccessibility
import dev.obed.miaulauncher.notif.NotifStore
import dev.obed.miaulauncher.settings.SettingsActivity
import dev.obed.miaulauncher.ui.Action
import dev.obed.miaulauncher.ui.ActionMenu
import dev.obed.miaulauncher.ui.DrawerHost
import dev.obed.miaulauncher.ui.DrawerPage
import dev.obed.miaulauncher.ui.DrawerSheet
import dev.obed.miaulauncher.ui.AppIconView
import dev.obed.miaulauncher.ui.AppLibraryPage
import dev.obed.miaulauncher.ui.Backdrop
import dev.obed.miaulauncher.ui.CellLayout
import dev.obed.miaulauncher.ui.ColorPicker
import dev.obed.miaulauncher.ui.ContinuousPager
import dev.obed.miaulauncher.ui.CustomizeHost
import dev.obed.miaulauncher.ui.CustomizeSheet
import dev.obed.miaulauncher.ui.DragPayload
import dev.obed.miaulauncher.ui.FolderPanel
import dev.obed.miaulauncher.ui.Glass
import dev.obed.miaulauncher.ui.GlassFrame
import dev.obed.miaulauncher.ui.Glyph
import dev.obed.miaulauncher.ui.HapticMenu
import dev.obed.miaulauncher.ui.IconRenderer
import dev.obed.miaulauncher.ui.Jiggle
import dev.obed.miaulauncher.ui.LibraryHost
import dev.obed.miaulauncher.ui.Motion
import dev.obed.miaulauncher.ui.PageIndicator
import dev.obed.miaulauncher.ui.SheetGesture
import dev.obed.miaulauncher.ui.Spotlight
import dev.obed.miaulauncher.ui.SpotlightHost
import dev.obed.miaulauncher.ui.Style
import dev.obed.miaulauncher.ui.WallpaperLayer
import dev.obed.miaulauncher.widgets.HomeDevicesWidget
import dev.obed.miaulauncher.widgets.WidgetController
import dev.obed.miaulauncher.widgets.WidgetFrame
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Escritorio "iOS 27" de MiauLauncher: fondo dibujado por el launcher (para el cristal y el desenfoque
 * progresivo), rejilla libre 4×6, dock cápsula flotante, micro-píldora de páginas, Biblioteca de apps como
 * última página, Spotlight al deslizar hacia abajo, Jiggle Mode 2.0 y menús Haptic Touch.
 *
 * La lógica de siempre (modelo en Rust, ediciones, arrastrar y soltar, bloqueo, widgets, archivos)
 * no cambia: solo cambia cómo se ve y cómo se toca.
 */
class LauncherActivity : FragmentActivity(), LibraryHost, SpotlightHost, CustomizeHost, DrawerHost {
    private val repo get() = MiauApp.instance.repo
    private lateinit var root: FrameLayout
    private lateinit var wallpaper: WallpaperLayer
    private lateinit var homeLayer: FrameLayout
    private lateinit var pager: ContinuousPager
    private lateinit var indicator: PageIndicator
    private lateinit var dockGlass: GlassFrame
    private lateinit var dock: CellLayout
    private lateinit var library: AppLibraryPage
    // Estilo clásico: cajón de la 0.2
    private lateinit var drawer: DrawerPage
    private lateinit var sheet: DrawerSheet
    private lateinit var scrim: View
    private lateinit var spotlight: Spotlight
    private lateinit var panel: FolderPanel
    private lateinit var customize: CustomizeSheet
    private lateinit var launchFx: dev.obed.miaulauncher.ui.LaunchOverlay
    /** Natsuki paseando detrás de los íconos (Ajustes › Escritorio). */
    private var pet: dev.obed.miaulauncher.ui.NatsukiPet? = null
    /** Ícono desde el que se abrió la última app (para volver hacia él). */
    private var launchedFrom: java.lang.ref.WeakReference<View>? = null
    private lateinit var editBar: LinearLayout
    private lateinit var widgets: WidgetController
    private val pages = ArrayList<CellLayout>()
    private var home: HomeV? = null
    override var cfg = Cfg.load()
    private var seenConfig = -1
    private var firstLayout = true
    private var insetTop = 0
    private var insetBottom = 0
    private var menu: HapticMenu? = null
    private var menuPopup: PopupWindow? = null
    private var menuSeq = 0
    private var sheetScale = 1f
    private var sheetAlpha = 1f
    private var reloadPosted = false
    private var currentDrag: DragPayload? = null
    private var dragView: View? = null
    private var dragOrigin: Triple<Int, Int, Int>? = null
    private var dragKey: String? = null
    private var popAt: Triple<Int, Int, Int>? = null // celda que acaba de recibir un ícono (página, x, y); página -1 = dock
    private var pendingIconKey: String? = null
    private var editing = false
    private var spotlightDrag = 0f
    private var lastWindowBlur = -1
    private var lastRenderBlur = -1
    private var mainTab = -1L
    private var dockPagerAlpha = 1f
    private var dockPagerShift = 0f
    private val bg = Executors.newSingleThreadExecutor()

    private val classic get() = Style.classic
    /** Página del cajón/Biblioteca dentro del pager (-1 si el cajón clásico es superpuesto). */
    private val drawerIndex get() = if (!classic || cfg.pagerDrawer) pages.size else -1
    private val pageCount get() = pages.size + if (drawerIndex >= 0) 1 else 0

    private val pickIcon = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let(::saveCustomIcon) }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { addFileShortcut(it, false) } }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { addFileShortcut(it, true) } }
    private val pickGlass = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let(::useGlassImage) }
    private val roleRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    private val storagePerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { Glass.reload() }
    private val allFilesAccess = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { Glass.reload() }

    private val reloadListener: () -> Unit = { requestReload() }
    private val badgeListener: () -> Unit = { updateBadges() }
    private val glassListener: () -> Unit = { applyFocus() }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = AppLock.reset()
    }

    // =====================================================================
    // Ciclo de vida
    // =====================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        migrateLook()
        Style.update(cfg)
        IconRenderer.update(cfg)
        Core.sheetSnap(false, false)
        HomeBridges.bridge.attach(this)
        widgets = WidgetController(this) { kind, w, h -> addWidget(kind, w, h) }

        root = object : FrameLayout(this) {
            override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
                super.onSizeChanged(w, h, ow, oh)
                Glass.setScreen(w, h)
            }
        }
        wallpaper = WallpaperLayer(this)
        homeLayer = FrameLayout(this).apply { clipChildren = false }
        pager = ContinuousPager(this)
        indicator = PageIndicator(this)
        dock = CellLayout(this, DOCK).apply { rows = 1 }
        dockGlass = GlassFrame(this, Glass.Material.CHROME, 36f.dp).apply { clipToOutline = false; clipChildren = false }
        library = AppLibraryPage(this, this)
        drawer = DrawerPage(this, this)
        sheet = DrawerSheet(this, drawer)
        scrim = View(this).apply { setBackgroundColor(android.graphics.Color.BLACK); alpha = 0f }
        spotlight = Spotlight(this, this, backdrop("spotlight"))
        panel = FolderPanel(this, backdrop("folder"))
        customize = CustomizeSheet(this, this, backdrop("dim:customize"))
        launchFx = dev.obed.miaulauncher.ui.LaunchOverlay(this, backdrop("launch"))
        editBar = buildEditBar()

        dockGlass.addView(dock, FrameLayout.LayoutParams(-1, -1))
        homeLayer.addView(pager, FrameLayout.LayoutParams(-1, -1))
        homeLayer.addView(indicator, FrameLayout.LayoutParams(-2, 26.dp, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        homeLayer.addView(dockGlass, FrameLayout.LayoutParams(-1, 86.dp, Gravity.BOTTOM))
        root.addView(wallpaper, FrameLayout.LayoutParams(-1, -1))
        root.addView(homeLayer, FrameLayout.LayoutParams(-1, -1))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        root.addView(sheet, FrameLayout.LayoutParams(-1, -1))
        root.addView(editBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.addView(spotlight, FrameLayout.LayoutParams(-1, -1))
        root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        root.addView(customize, FrameLayout.LayoutParams(-1, -1))
        root.addView(launchFx, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            insetTop = b.top; insetBottom = b.bottom
            applyInsets()
            ins
        }

        pager.onPageSettled = ::onPageSettled
        pager.onScroll = ::onPagerScroll
        pager.onVerticalFling = { dir -> if (!editing) gesture(if (dir > 0) cfg.swipeDown else cfg.swipeUp) }
        pager.sheetGesture = object : SheetGesture {
            private var toSheet = false
            override fun start(vertical: Boolean, sign: Int): Boolean {
                // Clásico: el cajón superpuesto sigue al dedo desde su lado.
                if (classic && !cfg.pagerDrawer && !editing) {
                    val opening = when (cfg.drawerDir) {
                        0 -> vertical && sign < 0
                        1 -> vertical && sign > 0
                        2 -> !vertical && sign > 0
                        else -> !vertical && sign < 0
                    }
                    if (opening) { dismissMenu(); drawer.refresh(); sheet.beginDrag(); toSheet = true; return true }
                }
                toSheet = false
                // Deslizar hacia abajo en el escritorio = Spotlight siguiendo al dedo.
                if (!vertical || sign <= 0 || editing || !Style.iosMotion || cfg.swipeDown != "search" || pager.currentPage >= pages.size) return false
                dismissMenu()
                spotlightDrag = 0f
                spotlight.drag(0f)
                return true
            }
            override fun move(deltaPx: Float) {
                if (toSheet) { sheet.dragBy(deltaPx); return }
                spotlightDrag += deltaPx / (root.height * 0.30f).coerceAtLeast(1f)
                spotlight.drag(spotlightDrag)
            }
            override fun end(velocityPx: Float) {
                if (toSheet) {
                    val before = Core.sheetPosition()
                    sheet.release(velocityPx)
                    if (Core.sheetIsOpen() && before < 0.55f) drawer.playStagger()
                    return
                }
                spotlight.release(velocityPx / root.height.coerceAtLeast(1))
            }
        }
        sheet.listener = object : DrawerSheet.Listener {
            override fun onSheetProgress(p: Float, t: FloatArray) {
                scrim.alpha = t[8] * 0.35f
                if (cfg.drawerDepth) { sheetScale = t[5]; sheetAlpha = t[6] } else { sheetScale = 1f; sheetAlpha = 1f }
                applyHomeTransform()
                if (cfg.drawerBlur) setWindowBlur(t[7])
            }
            override fun onSheetSettled(open: Boolean) {
                if (!open) { drawer.clearSearch(); drawer.scrollTop(); sheetScale = 1f; sheetAlpha = 1f; applyHomeTransform(); scrim.alpha = 0f }
            }
        }
        indicator.onScrub = { p -> pager.snapTo(p) }
        dock.onDrop = { _, x, _, p, _ -> handleDockDrop(x, p) }
        dock.onDragHover = { cx, _, _ -> dockPreview(cx) }
        dock.onDragExit = { resetDockPreview() }
        dock.onDragFinished = ::dragFinished
        dockGlass.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> pet?.floorChanged() }
        dock.onEmptyTap = { if (editing) exitEdit() }
        dock.onEmptyLongPress = { _, _ -> if (Style.iosMotion) enterEdit() }

        repo.addListener(reloadListener)
        NotifStore.observe(badgeListener)
        Glass.addListener(glassListener)
        repo.refresh()
        reload()

        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHomePage()
        })
        askDefaultLauncherOnce()
    }

    override fun onStart() { super.onStart(); widgets.start(); Jiggle.paused = false }
    override fun onStop() {
        super.onStop()
        widgets.stop()
        Jiggle.paused = true
        // Al salir del launcher todo queda limpio: ningún menú ni desenfoque se queda a medias.
        dismissMenu()
        if (panel.isOpen) panel.closeNow()
        spotlight.closeNow()
        customize.closeNow()
        dragFinished() // un arrastre interrumpido (pantalla apagada) no deja íconos ocultos ni páginas pasando solas
    }

    override fun onResume() {
        super.onResume()
        if (MiauApp.instance.configVersion != seenConfig) reload()
        returnFromApp()
        AppLock.leftAll()
        sanitizeFocus()
        pet?.resume()
        dev.obed.miaulauncher.apk.Updater.autoCheck(this)
    }

    override fun onPause() {
        super.onPause()
        spotlight.close()
        pet?.pause()
    }

    private fun syncPet() {
        if (cfg.petEnabled == (pet != null)) return
        pet?.let { it.pause(); homeLayer.removeView(it); pet = null; return }
        pet = dev.obed.miaulauncher.ui.NatsukiPet(this) {
            // Camina sobre el dock (o sobre la barra de navegación si no hay dock).
            if (dockGlass.visibility == View.VISIBLE && dockGlass.height > 0) dockGlass.top.toFloat() // sin su desplazamiento: en la Biblioteca el dock se hunde, el piso no
            else (homeLayer.height - insetBottom).toFloat()
        }.also {
            homeLayer.addView(it, 0, FrameLayout.LayoutParams(-1, -1)) // detrás de las páginas: pasa por detrás de las apps
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) it.resume()
        }
    }

    /**
     * Natsuki está detrás de los íconos y no recibe toques por sí misma: si el dedo cae sobre ella y no
     * sobre una app, un widget o un botón, el gesto completo es para ella (agarrarla, saltito, pirueta).
     */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        val p = pet ?: return super.dispatchTouchEvent(e)
        val loc = IntArray(2).also { p.getLocationOnScreen(it) }
        val x = e.rawX - loc[0]; val y = e.rawY - loc[1]
        if (p.holding) { p.touch(e, x, y); return true }
        if (e.actionMasked == MotionEvent.ACTION_DOWN && e.pointerCount == 1 && p.isShown && !homeBusy() && p.hits(x, y) && !touchableAt(homeLayer, e.rawX, e.rawY)) {
            p.touch(e, x, y); return true
        }
        return super.dispatchTouchEvent(e)
    }

    private fun homeBusy() = editing || menu?.isShowing == true || panel.isOpen || customize.isOpen || spotlight.isShowing ||
        Core.sheetPosition() > 0.01f || launchFx.visibility == View.VISIBLE || focusLevels.values.any { it > 0.01f }

    /** ¿Hay algo que se toca (app, carpeta, widget, botón) bajo ese punto de la pantalla? */
    private fun touchableAt(v: View, rx: Float, ry: Float): Boolean {
        if (!v.isShown || v === pet) return false
        val r = android.graphics.Rect()
        if (!v.getGlobalVisibleRect(r) || !r.contains(rx.toInt(), ry.toInt())) return false
        if (v is AppIconView || v is dev.obed.miaulauncher.widgets.WidgetFrame || v is PageIndicator || v.hasOnClickListeners()) return true
        if (v is android.view.ViewGroup) for (i in v.childCount - 1 downTo 0) if (touchableAt(v.getChildAt(i), rx, ry)) return true
        return false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            val busy = menu?.isShowing == true || panel.isOpen || customize.isOpen || spotlight.isShowing || editing
            dismissMenu()
            if (panel.isOpen) panel.close()
            customize.close()
            spotlight.close()
            library.back()
            if (sheet.isShowing) sheet.close()
            if (editing) exitEdit()
            if (!busy) pager.snapTo(home?.homePage ?: 0)
        }
    }

    override fun onDestroy() {
        repo.removeListener(reloadListener)
        NotifStore.forget(badgeListener)
        Glass.removeListener(glassListener)
        runCatching { unregisterReceiver(screenOff) }
        Jiggle.stop()
        bg.shutdown(); libExec.shutdown()
        Thread { Core.flush() }.start()
        super.onDestroy()
    }

    @Deprecated("Requerido por AppWidgetHost.startAppWidgetConfigureActivityForResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!widgets.onConfigureResult(requestCode, resultCode)) {
            @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private fun askDefaultLauncherOnce() {
        val rm = getSystemService(RoleManager::class.java) ?: return
        val prefs = getSharedPreferences("miau", MODE_PRIVATE)
        if (rm.isRoleHeld(RoleManager.ROLE_HOME) || prefs.getBoolean("asked_default", false)) return
        prefs.edit().putBoolean("asked_default", true).apply()
        dialog().setTitle("¿Usar MiauLauncher como inicio?")
            .setMessage("Para que el botón de inicio abra MiauLauncher y funcionen los accesos de las apps, elígelo como launcher predeterminado.")
            .setPositiveButton("Elegir") { _, _ -> roleRequest.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME)) }
            .setNegativeButton("Ahora no", null).show()
    }

    /** Una sola vez al llegar a la v0.3: valores del aspecto espacial (rejilla 4×6, dock de 4, resortes 0.75/400…). */
    private fun migrateLook() {
        val c = Cfg.load()
        if (c.lookVersion >= LookPreset.VERSION) { cfg = c; return }
        LookPreset.apply(c.o)
        c.save()
        cfg = Cfg.load()
    }

    // =====================================================================
    // Fondo: desenfoque progresivo y oscurecido
    // =====================================================================

    /** Nivel de cada capa abierta (menú, carpeta, Spotlight…). Las que empiezan con "dim:" solo oscurecen. */
    private val focusLevels = HashMap<String, Float>()

    /** Cada capa pide su nivel con su propio id; al terminar lo libera (nunca queda un desenfoque pegado). */
    private fun backdrop(id: String) = object : Backdrop {
        override fun focus(progress: Float) { focusLevels[id] = progress; applyFocus() }
        override fun release() { focusLevels.remove(id); applyFocus() }
    }

    /** Quita niveles de capas que ya no están a la vista (red de seguridad). */
    private fun sanitizeFocus() {
        if (menu == null) focusLevels.keys.removeAll { it.startsWith("menu") || it.startsWith("dim:menu") }
        if (!panel.isOpen && panel.visibility != View.VISIBLE) focusLevels.remove("folder")
        if (!spotlight.isShowing) focusLevels.remove("spotlight")
        if (!customize.isOpen && customize.visibility != View.VISIBLE) focusLevels.remove("dim:customize")
        if (launchFx.visibility != View.VISIBLE) focusLevels.remove("launch")
        applyFocus()
    }

    private var focusBlur = 0f

    private fun applyFocus() {
        var b = 0f; var d = 0f
        for ((k, p) in focusLevels) { if (!k.startsWith("dim:")) b = maxOf(b, p); d = maxOf(d, p) }
        b = b.coerceIn(0f, 1f); d = d.coerceIn(0f, 1f)
        if (!Style.iosMotion) b = 0f // clásico sin interacción iOS: solo oscurece, como en la 0.2
        focusBlur = b
        wallpaper.blur = b
        wallpaper.extraDim = d * (if (b > 0f) 0.22f else 0.3f)
        applyHomeTransform()
        setContentBlur(if (cfg.blurContent) b else 0f)
        if (!wallpaper.drawsWallpaper) setWindowBlur(b)
        placeDock()
    }

    /** Dock y píldora: se hunden hacia la Biblioteca y también mientras aparece Spotlight, que ocupa su sitio. */
    private fun placeDock() {
        val sp = (focusLevels["spotlight"] ?: 0f).coerceIn(0f, 1f)
        indicator.translationY = sp * 40.dp
        dockGlass.alpha = dockPagerAlpha * (1f - sp)
        dockGlass.translationY = dockPagerShift + sp * (dockGlass.height + 24.dp)
    }

    /** Profundidad: menús y cajón alejan un poco el escritorio. */
    private fun applyHomeTransform() {
        val s = (1f - 0.045f * focusBlur) * sheetScale
        homeLayer.scaleX = s; homeLayer.scaleY = s
        homeLayer.alpha = (1f - 0.18f * focusBlur) * sheetAlpha
    }

    /** Desenfoque de los íconos que quedan detrás (Android 12+, en escalones para no saturar la GPU). */
    private fun setContentBlur(f: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        // Pocos escalones: cada cambio de radio obliga a la GPU a rehacer el desenfoque de toda la pantalla.
        val step = (f * 6).roundToInt()
        if (step == lastRenderBlur) return
        lastRenderBlur = step
        homeLayer.setRenderEffect(if (step == 0) null else {
            val r = step * 3f.dp
            RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
        })
    }

    /** Respaldo sin acceso al fondo: el desenfoque entre ventanas del sistema, si el teléfono lo permite. */
    private fun setWindowBlur(f: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        if (!getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled) return
        val step = (f * 8).toInt()
        if (step == lastWindowBlur) return
        lastWindowBlur = step
        window.setBackgroundBlurRadius(step * 5.dp)
    }

    // =====================================================================
    // Construcción
    // =====================================================================

    /** Varias notificaciones seguidas (apps, íconos…) se juntan en una sola recarga por cuadro. */
    private fun requestReload() {
        if (reloadPosted) return
        reloadPosted = true
        root.post { reloadPosted = false; reload() }
    }

    private fun reload() {
        reloadPosted = false
        if (isDestroyed) return
        cfg = Cfg.load()
        Style.update(cfg)
        IconRenderer.update(cfg)
        seenConfig = MiauApp.instance.configVersion
        syncPet()
        val h = HomeV.load()
        home = h
        if (mainTab < 0) mainTab = runCatching { DrawerV.load(-1).tab }.getOrDefault(-1L)

        WindowCompat.getInsetsController(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (cfg.statusBarVisible) show(WindowInsetsCompat.Type.statusBars()) else hide(WindowInsetsCompat.Type.statusBars())
        }
        wallpaper.dim = cfg.wallpaperDim
        pager.haptics = cfg.pageHaptics

        val keep = if (firstLayout) h.homePage else pager.currentPage.coerceAtMost(h.pages.size)
        firstLayout = false

        while (pages.size < h.pages.size) pages += newPage(pages.size)
        while (pages.size > h.pages.size) pages.removeAt(pages.lastIndex)
        pager.removeAllViews()
        pages.forEachIndexed { i, cl ->
            cl.pageIndex = i
            cl.cols = h.cols; cl.rows = h.rows
            cl.removeAllViews()
            for (p in h.pages[i]) cl.put(viewFor(p, i), p.x, p.y, p.w, p.h)
            cl.pruneMemory()
            pager.addView(cl)
        }
        widgets.retain(h.pages.flatten().mapNotNullTo(HashSet()) { (it.item as? ItemV.Widget)?.id })
        (library.parent as? ViewGroup)?.removeView(library)
        if (!classic) {
            // iOS: Biblioteca de apps como última página.
            if (drawer.parent === pager) pager.removeView(drawer)
            sheet.visibility = View.GONE
            pager.addView(library)
            library.refresh()
        } else if (cfg.pagerDrawer) {
            // Clásico: el cajón como página lateral.
            (drawer.parent as? ViewGroup)?.removeView(drawer)
            drawer.inSheet = false
            drawer.clipToOutline = false
            drawer.translationX = 0f; drawer.translationY = 0f; drawer.scaleX = 1f; drawer.scaleY = 1f; drawer.alpha = 1f
            pager.addView(drawer)
            sheet.visibility = View.GONE
        } else {
            // Clásico: cajón superpuesto que sale desde un borde.
            sheet.adopt()
            sheet.configure(cfg.drawerDir, cfg.drawerAnimIndex, cfg.drawerCorner, cfg.stiffness * 0.9f, cfg.damping, cfg.drawerBg)
        }
        if (classic) drawer.refresh()
        buildDock(h)

        indicator.pill = !classic
        indicator.style = cfg.pageIndicator
        indicator.count = pages.size
        indicator.stripCount = pageCount
        indicator.visibility = if (cfg.pageIndicator == "none" || pages.size < 2) View.GONE else View.VISIBLE
        (indicator.layoutParams as FrameLayout.LayoutParams).width = if (classic) -1 else -2

        pager.verticalBlockedPage = drawerIndex
        pager.edgeSheet = if (!classic || cfg.pagerDrawer) 0 else when (cfg.drawerDir) { 2 -> -1; 3 -> 1; else -> 0 }
        val wrap = cfg.infiniteScroll && pageCount > 1 && (!classic || cfg.pagerDrawer || cfg.drawerDir < 2)
        indicator.wrap = wrap
        if (pager.configure(pageCount, wrap, cfg.transitionIndex, cfg.stiffness, cfg.damping)) pager.snapTo(keep.coerceIn(0, pageCount - 1), animate = false)
        onPagerScroll(Core.pagerPosition())
        applyInsets()
        pages.firstOrNull()?.post { pages.firstOrNull()?.let { widgets.setCellSize(it.cellW, it.cellH, it.cols) } }
        if (editing) setEditDecor(true)
        popDropped()
        prewarmIcons()
    }

    /** Íconos de las otras páginas, carpetas y el cajón se pintan en segundo plano antes de verse. */
    private fun prewarmIcons() {
        val size = (IconRenderer.baseSize * cfg.iconScale).toInt()
        val items = ArrayList<Pair<String, android.graphics.drawable.Drawable>>()
        home?.pages?.forEach { pg -> pg.forEach { pl ->
            when (val it = pl.item) {
                is ItemV.App -> items += IconRenderer.keyOf(it.app) to repo.icon(it.app)
                is ItemV.Folder -> it.apps.forEach { a -> items += IconRenderer.keyOf(a) to repo.icon(a) }
                else -> {}
            }
        } }
        IconRenderer.prewarm(items, size)
    }

    private fun applyInsets() {
        val dockVisible = dockGlass.visibility == View.VISIBLE
        val iconPx = (IconRenderer.baseSize * cfg.iconScale).toInt()
        val used: Int
        if (classic) {
            // Dock de la 0.2: a lo ancho, pegado abajo.
            val dockH = (84.dp * cfg.iconScale).toInt() + insetBottom
            (dockGlass.layoutParams as FrameLayout.LayoutParams).apply { height = dockH; setMargins(10.dp, 0, 10.dp, 0) }
            dock.setPadding(4.dp, 0, 4.dp, insetBottom)
            used = if (dockVisible) dockH else insetBottom
            (indicator.layoutParams as FrameLayout.LayoutParams).bottomMargin = used
            val indicatorH = if (indicator.visibility == View.VISIBLE) 22.dp else 0
            pages.forEach { it.setPadding(8.dp, insetTop + 8.dp, 8.dp, used + indicatorH) }
        } else {
            val dockH = iconPx + 28.dp
            val dockBottom = insetBottom + 16.dp
            (dockGlass.layoutParams as FrameLayout.LayoutParams).apply { height = dockH; setMargins(16.dp, 0, 16.dp, dockBottom) }
            dock.setPadding(8.dp, 0, 8.dp, 0)
            used = if (dockVisible) dockBottom + dockH else insetBottom + 8.dp
            (indicator.layoutParams as FrameLayout.LayoutParams).bottomMargin = used + 10.dp
            val indicatorH = if (indicator.visibility == View.VISIBLE) 26.dp + 20.dp else 12.dp
            pages.forEach { it.setPadding(10.dp, insetTop + 14.dp, 10.dp, used + indicatorH) }
        }
        styleDock()
        drawer.setInsets(insetTop, insetBottom)
        (editBar.layoutParams as FrameLayout.LayoutParams).topMargin = insetTop + 6.dp
        library.setInsets(insetTop, insetBottom)
        customize.setBottomInset(insetBottom)
        dockGlass.requestLayout(); indicator.requestLayout()
    }

    /** Fondo del dock: cápsula de cristal (iOS), o el de la 0.2 con cristal opcional. */
    private fun styleDock() {
        if (!classic) {
            dockGlass.setRadius(36f.dp); dockGlass.glass.material = Glass.Material.CHROME
            dockGlass.background = dockGlass.glass
        } else if (Style.glassOn) {
            dockGlass.setRadius(cfg.dockRadius.dp); dockGlass.glass.material = Glass.Material.CHROME
            dockGlass.background = dockGlass.glass
        } else {
            dockGlass.setRadius(cfg.dockRadius.dp)
            dockGlass.background = if (android.graphics.Color.alpha(cfg.dockBg) > 0) rounded(cfg.dockBg, cfg.dockRadius) else null
        }
    }

    private fun newPage(i: Int) = CellLayout(this, i).apply {
        onEmptyLongPress = { _, _ -> if (Style.iosMotion) { if (!editing) enterEdit() } else homeMenu(this) }
        onEmptyTap = { if (editing) exitEdit() }
        onDoubleTap = { gesture(cfg.doubleTap) }
        onDrop = { cl, x, y, p, center -> handleDrop(cl.pageIndex, x, y, p, center) }
        onDragHover = { cx, cy, xInPager ->
            pager.dragHover(xInPager)
            // Clásico: el menú se cierra en cuanto el ícono sale de su celda.
            val o = dragOrigin
            if ((menu != null || menuPopup != null) && (o == null || o.first != pageIndex || o.second != cx || o.third != cy)) dismissMenu()
        }
        onDragFinished = ::dragFinished
    }

    private fun styleIcon(v: AppIconView, labels: Boolean, scale: Float = cfg.iconScale) {
        v.showLabel = labels
        v.iconScale = scale
        v.setLabelStyle(cfg.labelSizeSp.sp, cfg.labelColor, cfg.labelShadow)
    }

    private fun badgeOf(pkg: String) = if (cfg.showBadges) NotifStore.counts[pkg] ?: 0 else 0

    private fun appIcon(a: AppV, labels: Boolean) = AppIconView(this).apply {
        styleIcon(this, labels)
        icon = repo.icon(a)
        iconKey = IconRenderer.keyOf(a)
        label = a.label
        locked = a.locked
        tag = a.pkg
        badgeCount = badgeOf(a.pkg)
        setOnClickListener { if (!editing) launchApp(a, this) }
    }

    override fun makeIcon(app: AppV, sizePx: Int, label: Boolean): AppIconView = appIcon(app, label).apply {
        fixedIconPx = sizePx
        setLabelStyle(11f.sp, 0xFFFFFFFF.toInt(), true)
    }

    private fun keyOfItem(it: ItemV) = when (it) {
        is ItemV.App -> "a:" + it.app.key
        is ItemV.Folder -> "f:${it.id}"
        is ItemV.Widget -> "w:${it.id}"
        is ItemV.FileItem -> "file:${it.id}"
    }

    private fun viewFor(p: PlacedV, page: Int): View {
        val v: View = when (val it = p.item) {
            is ItemV.App -> appIcon(it.app, cfg.showLabelsHome).apply {
                setOnLongClickListener { v ->
                    pressAndLift(v, DragPayload.FromHome(page, p.x, p.y, p.w, p.h, it.app.key), Triple(page, p.x, p.y)) { appMenuFull(v, it.app, Origin.Home(page, p.x, p.y)) }
                    true
                }
                onLiftDrag = { v -> startDragFrom(v, DragPayload.FromHome(page, p.x, p.y, p.w, p.h, it.app.key), Triple(page, p.x, p.y)) }
                onRemove = { v -> confirmRemoveApp(v, it.app, page, p) }
                onResize = { ph, dx, dy -> resizeDrag(page, p, this, ph, dx, dy, square = true) }
            }
            is ItemV.Folder -> AppIconView(this).apply {
                styleIcon(this, cfg.showLabelsHome)
                label = it.name
                folderIcons = it.apps.take(9).map { a -> IconRenderer.keyOf(a) to repo.icon(a) }
                folderTint = it.color
                tag = it.apps.map { a -> a.pkg }
                badgeCount = it.apps.sumOf { a -> badgeOf(a.pkg) }
                setOnClickListener { v -> openFolder(it, v) }
                setOnLongClickListener { v ->
                    pressAndLift(v, DragPayload.FromHome(page, p.x, p.y, p.w, p.h, null), Triple(page, p.x, p.y)) { folderMenu(v, it, page, p) }
                    true
                }
                onLiftDrag = { v -> startDragFrom(v, DragPayload.FromHome(page, p.x, p.y, p.w, p.h, null), Triple(page, p.x, p.y)) }
                onRemove = { v -> showMenu(v, listOf(
                    Action("Quitar carpeta del inicio", glyph = Glyph.Kind.TRASH, destructive = true) { edit(Edits.remove(page, p.x, p.y)) },
                ), lift = false) }
                onResize = { ph, dx, dy -> resizeDrag(page, p, this, ph, dx, dy, square = true) }
            }
            is ItemV.Widget -> widgets.viewFor(it.id, it.kind) {}.apply {
                val frame = this
                onLongPress = {
                    pressAndLift(frame, DragPayload.FromHome(page, p.x, p.y, p.w, p.h, null), Triple(page, p.x, p.y)) { widgetMenu(page, p, it) }
                }
                onLiftDrag = { v -> startDragFrom(v, DragPayload.FromHome(page, p.x, p.y, p.w, p.h, null), Triple(page, p.x, p.y)) }
                onRemove = {
                    val r = Edits.run(Edits.remove(page, p.x, p.y))
                    widgets.release(r.removedWidgets); reload()
                }
                onResize = { ph, dx, dy -> resizeDrag(page, p, this, ph, dx, dy, square = false) }
            }
            is ItemV.FileItem -> AppIconView(this).apply {
                styleIcon(this, cfg.showLabelsHome)
                label = it.name
                iconKey = "file:${it.id}"
                fileBadge = if (it.mime == DocumentsContract.Document.MIME_TYPE_DIR) "📁" else it.name.substringAfterLast('.', "?")
                loadThumb(this, it)
                setOnClickListener { _ -> if (!editing) openFile(it) }
                setOnLongClickListener { v ->
                    pressAndLift(v, DragPayload.FromHome(page, p.x, p.y, 1, 1, null), Triple(page, p.x, p.y)) {
                        showMenu(v, listOfNotNull(
                            Action("Abrir con…", glyph = Glyph.Kind.FILE) { openFile(it, chooser = true) },
                            if (Style.iosMotion) Action("Editar pantalla de inicio", glyph = Glyph.Kind.GRID) { enterEdit() } else null,
                            Action("Quitar", glyph = Glyph.Kind.TRASH, destructive = true) { edit(Edits.remove(page, p.x, p.y)) },
                        ))
                    }
                    true
                }
                onLiftDrag = { v -> startDragFrom(v, DragPayload.FromHome(page, p.x, p.y, 1, 1, null), Triple(page, p.x, p.y)) }
                onRemove = { edit(Edits.remove(page, p.x, p.y)) }
                resizable = false
            }
        }
        v.setTag(R.id.cell_key, keyOfItem(p.item))
        return v
    }

    /**
     * Mantener presionado: menú. En el estilo clásico (sin interacción iOS) además se levanta al instante,
     * como en la 0.2; con interacción iOS se levanta al mover el dedo.
     */
    private fun pressAndLift(v: View, payload: DragPayload, origin: Triple<Int, Int, Int>?, showMenuFor: () -> Unit) {
        showMenuFor()
        if (!Style.iosMotion) startDragFrom(v, payload, origin, keepMenu = true)
    }

    private val maxDock get() = if (classic) 7 else 4

    private fun buildDock(h: HomeV) {
        val slots = cfg.dockSlots.coerceIn(0, maxDock)
        val show = cfg.showDock && slots > 0
        dockGlass.visibility = if (show) View.VISIBLE else View.GONE
        dock.cols = slots.coerceAtLeast(1)
        dock.removeAllViews()
        h.dock.take(slots).forEachIndexed { i, item ->
            val a = (item as? ItemV.App)?.app ?: return@forEachIndexed
            dock.put(appIcon(a, false).apply {
                setOnLongClickListener { v ->
                    pressAndLift(v, DragPayload.FromDock(i, a.key), Triple(DOCK, i, 0)) { appMenuFull(v, a, Origin.Dock(i)) }
                    true
                }
                onLiftDrag = { v -> startDragFrom(v, DragPayload.FromDock(i, a.key), Triple(DOCK, i, 0)) }
                onRemove = { edit(Edits.setDock(dockKeys().filterIndexed { j, _ -> j != i })) }
                resizable = false
                setTag(R.id.cell_key, "d:" + a.key)
            }, i, 0)
        }
        dock.pruneMemory()
    }

    private fun updateBadges() {
        fun walk(g: ViewGroup) {
            for (i in 0 until g.childCount) {
                val v = g.getChildAt(i)
                if (v is AppIconView) when (val t = v.tag) {
                    is String -> v.badgeCount = badgeOf(t)
                    is List<*> -> v.badgeCount = t.sumOf { badgeOf(it as String) } // carpeta
                }
            }
        }
        pages.forEach(::walk); walk(dock)
    }

    /** Rebote del ícono que se acaba de soltar. */
    private fun popDropped() {
        val (page, x, y) = popAt ?: return
        popAt = null
        val layout = if (page == DOCK) dock else pages.getOrNull(page) ?: return
        layout.post {
            layout.childAt(x, y)?.let { v -> (v as? AppIconView)?.popIn() ?: v.apply { scaleX = 0.85f; scaleY = 0.85f; Motion.scale(this, 1f) } }
        }
    }

    // =====================================================================
    // Modo edición (Jiggle Mode 2.0)
    // =====================================================================

    private fun buildEditBar(): LinearLayout {
        fun circle(kind: Glyph.Kind, onClick: (View) -> Unit) = GlassFrame(this, Glass.Material.CHROME, -1f).apply {
            addView(ImageView(context).apply { setImageDrawable(Glyph(kind, 0xFFFFFFFF.toInt(), 0.1f)); setPadding(11.dp, 11.dp, 11.dp, 11.dp) })
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onClick(this) }
        }
        fun pill(t: String, onClick: () -> Unit) = GlassFrame(this, Glass.Material.CHROME, -1f).apply {
            addView(TextView(context).apply {
                text = t; textSize = 15f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER; setPadding(18.dp, 0, 18.dp, 0)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            }, FrameLayout.LayoutParams(-2, -1))
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onClick() }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14.dp, 0, 14.dp, 0)
            addView(circle(Glyph.Kind.PLUS) { addMenu(it) }, LinearLayout.LayoutParams(42.dp, 42.dp))
            addView(circle(Glyph.Kind.MORE) { pageMenu(it) }, LinearLayout.LayoutParams(42.dp, 42.dp).apply { marginStart = 10.dp })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(pill("Personalizar") { customize.open() }, LinearLayout.LayoutParams(-2, 42.dp))
            addView(pill("Listo") { exitEdit() }, LinearLayout.LayoutParams(-2, 42.dp).apply { marginStart = 10.dp })
            visibility = View.GONE
        }
    }

    private fun enterEdit() {
        if (editing || !Style.iosMotion) return
        editing = true
        dismissMenu()
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        setEditDecor(true)
        Jiggle.start()
        // Las páginas se encogen un poco hacia abajo para dejar sitio a la barra de edición.
        pager.pivotX = pager.width / 2f
        pager.pivotY = (pages.firstOrNull()?.let { it.height - it.paddingBottom } ?: pager.height).toFloat()
        Motion.scale(pager, 0.92f)
        editBar.visibility = View.VISIBLE
        editBar.alpha = 0f; editBar.translationY = -24f.dp
        Motion.fade(editBar, 1f); Motion.spring(editBar, DynamicAnimation.TRANSLATION_Y, 0f)
    }

    private fun exitEdit() {
        if (!editing) return
        editing = false
        Jiggle.stop()
        setEditDecor(false)
        Motion.scale(pager, 1f)
        Motion.spring(editBar, DynamicAnimation.TRANSLATION_Y, -24f.dp)
        Motion.fade(editBar, 0f) { if (!editing) editBar.visibility = View.GONE }
    }

    private fun setEditDecor(on: Boolean) {
        fun mark(v: View) {
            when (v) {
                is AppIconView -> v.editMode = on
                is WidgetFrame -> v.editMode = on
            }
            if (on) Jiggle.register(v)
        }
        pages.forEach { cl -> for (i in 0 until cl.childCount) mark(cl.getChildAt(i)) }
        for (i in 0 until dock.childCount) mark(dock.getChildAt(i))
    }

    /** Arrastrar el tirador de la esquina: vista previa de celdas y, al soltar, el tamaño nuevo. */
    private fun resizeDrag(page: Int, p: PlacedV, v: View, phase: Int, dx: Float, dy: Float, square: Boolean) {
        val cl = pages.getOrNull(page) ?: return
        when (phase) {
            0 -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); cl.showSizeGhost(v, p.w, p.h) }
            1 -> { val (w, h) = cl.spanFor(v, dx, dy, square); cl.showSizeGhost(v, w, h) }
            2 -> {
                cl.showSizeGhost(null)
                val (w, h) = cl.spanFor(v, dx, dy, square)
                if (w != p.w || h != p.h) {
                    val r = Edits.run(Edits.resize(page, p.x, p.y, w, h))
                    if (!r.ok) toast(r.error ?: "No hay espacio para ese tamaño")
                    reload()
                }
            }
            else -> cl.showSizeGhost(null)
        }
    }

    private fun confirmRemoveApp(v: View, a: AppV, page: Int, p: PlacedV) {
        showMenu(v, listOf(
            Action("Quitar de la pantalla de inicio", glyph = Glyph.Kind.MINUS) { edit(Edits.remove(page, p.x, p.y)) },
            Action("Desinstalar app", glyph = Glyph.Kind.TRASH, destructive = true) { uninstall(a) },
        ), lift = false)
    }

    private fun addMenu(anchor: View) = showMenu(anchor, listOf(
        Action("Widget", glyph = Glyph.Kind.WIDGET) { widgets.showPicker() },
        Action("Acceso a un archivo", glyph = Glyph.Kind.FILE) { pickFile.launch(arrayOf("*/*")) },
        Action("Acceso a una carpeta", glyph = Glyph.Kind.FOLDER) { pickFolder.launch(null) },
        Action("Google Home", glyph = Glyph.Kind.HOME) { showHomePanel() },
    ), lift = false)

    private fun pageMenu(anchor: View) {
        val page = currentHomePage()
        showMenu(anchor, listOf(
            Action("Nueva página", glyph = Glyph.Kind.PAGE) { edit(Edits.addPage(page + 1)); pager.snapTo(page + 1) },
            Action("Usar como página principal", glyph = Glyph.Kind.STAR) { edit(Edits.setHomePage(page)) },
            Action("Fondo de pantalla", glyph = Glyph.Kind.WALLPAPER) {
                runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Fondo de pantalla")) }
            },
            Action("Gestor de APKs", glyph = Glyph.Kind.APPS) { openApkManager() },
            Action("Ajustes de MiauLauncher", glyph = Glyph.Kind.GEAR) { openSettings() },
            Action("Eliminar esta página", glyph = Glyph.Kind.REMOVE_PAGE, destructive = true) {
                val r = Edits.run(Edits.removePage(page))
                if (!r.ok) toast(r.error ?: "") else widgets.release(r.removedWidgets)
                reload()
            },
        ), lift = false)
    }

    // =====================================================================
    // Navegación y gestos
    // =====================================================================

    private fun onPageSettled(p: Int) {
        if (p != drawerIndex) { library.back(); if (classic) drawer.clearSearch() }
    }

    private fun onPagerScroll(pos: Float) {
        indicator.position = pos
        // La Biblioteca solo calcula sus datos cuando va a verse.
        if (!classic && drawerIndex >= 0) library.nearby = abs(drawerIndex - pos) < 1.2f || (cfg.infiniteScroll && pos < 0.2f)
        // Hacia la Biblioteca el dock se hunde y desaparece (sin página de Biblioteca, siempre a la vista).
        val n = pageCount.toFloat()
        var d = if (drawerIndex < 0) 1f else drawerIndex - pos
        if (indicator.wrap && drawerIndex >= 0) d = ((d + n / 2) % n + n) % n - n / 2
        val a = abs(d).coerceIn(0f, 1f)
        dockPagerAlpha = a
        dockPagerShift = (1 - a) * (dockGlass.height + 24.dp)
        placeDock()
    }

    private fun goHomePage() {
        when {
            menu?.isShowing == true -> dismissMenu()
            customize.isOpen -> customize.close()
            spotlight.isShowing -> spotlight.close()
            panel.isOpen -> panel.close()
            classic && drawer.clearSearch() -> {}
            sheet.isShowing -> sheet.close()
            library.back() -> {}
            editing -> exitEdit()
            else -> pager.snapTo(home?.homePage ?: 0)
        }
    }

    private fun openLibrary(search: Boolean = false) {
        if (classic) {
            if (cfg.pagerDrawer) pager.snapTo(drawerIndex)
            else { drawer.refresh(); sheet.open(true); drawer.post { drawer.playStagger() } }
            if (search) drawer.postDelayed({ drawer.focusSearch() }, 260)
            return
        }
        pager.snapTo(drawerIndex)
        if (search) library.postDelayed({ library.enterList(focus = true) }, 280)
    }

    private fun gesture(action: String) {
        when (action) {
            "notifications" -> expandNotifications()
            "drawer" -> openLibrary()
            "search" -> if (Style.iosMotion) spotlight.open() else openLibrary(search = true)
            "google_home" -> showHomePanel()
            "settings" -> openSettings()
            "lock_screen" -> if (!MiauAccessibility.lockScreen()) {
                dialog().setTitle("Bloquear con doble toque")
                    .setMessage("Activa «MiauLauncher: bloqueo reforzado y gestos» en Accesibilidad para poder bloquear la pantalla con doble toque.")
                    .setPositiveButton("Abrir Accesibilidad") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .setNegativeButton("Cancelar", null).show()
            }
        }
    }

    @SuppressLint("WrongConstant")
    private fun expandNotifications() {
        val ok = runCatching {
            val sb = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sb)
        }.isSuccess
        if (!ok && !MiauAccessibility.notifications()) toast("No se pudo abrir la barra de notificaciones")
    }

    // =====================================================================
    // Biblioteca de apps (LibraryHost)
    // =====================================================================

    override fun launchApp(app: AppV, from: View) {
        if (app.locked) AppLock.require(this, app.pkg, "Desbloquear ${app.label}") { startApp(app, from) }
        else startApp(app, from)
    }

    /** «Zoom» lo dibuja el launcher (LaunchOverlay); las demás animaciones las pide al sistema. */
    private fun startApp(app: AppV, from: View) {
        if (cfg.appOpenAnim != "zoom" || !from.isAttachedToWindow || launchFx.covering) return repo.launch(app, from)
        val rect = dev.obed.miaulauncher.ui.LaunchOverlay.rectOf(from, root)
        // Desde un buscador (tecla Ir) no hay ícono a la vista: se usa el de la app.
        val bmp = if (from is AppIconView) dev.obed.miaulauncher.ui.LaunchOverlay.snapshot(from)
        else IconRenderer.icon(IconRenderer.keyOf(app), repo.icon(app), IconRenderer.baseSize)
        launchedFrom = java.lang.ref.WeakReference(from)
        launchFx.open(rect, bmp, rect.width() * 0.225f) {
            repo.launch(app, from, ActivityOptions.makeCustomAnimation(this, R.anim.open_after_card, R.anim.none).toBundle())
            // Si la app no llega a tapar el launcher (falló o es translúcida), deshace la animación.
            root.postDelayed({ if (launchFx.covering && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) returnFromApp() }, 1500)
        }
    }

    /** Al volver al launcher, la tarjeta regresa a su ícono. */
    private fun returnFromApp() {
        // pending: aún no se lanza y cerrar cancelaría la apertura. Sin covering: ya está volviendo a su ícono.
        if (!launchFx.covering || launchFx.pending) return
        val v = launchedFrom?.get()?.takeIf { it.isAttachedToWindow && it.isShown }
        // El escritorio está alejado por el efecto de fondo; se mide como quedará al terminar, o la tarjeta caería corrida.
        val s = homeLayer.scaleX
        homeLayer.scaleX = sheetScale; homeLayer.scaleY = sheetScale
        val r = v?.let { dev.obed.miaulauncher.ui.LaunchOverlay.rectOf(it, root) }
        homeLayer.scaleX = s; homeLayer.scaleY = s
        launchFx.close(r)
        launchedFrom = null
    }

    override fun libraryAppMenu(anchor: View, app: AppV) = appMenuFull(anchor, app, Origin.Library)

    override fun startLibraryDrag(view: View, app: AppV) {
        dismissMenu()
        if (panel.isOpen) panel.closeNow()
        startDragFrom(view, DragPayload.FromDrawer(app.key, mainTab), null, ghost = false)
        pager.snapTo(home?.homePage ?: 0)
        library.back()
    }

    private val libExec = Executors.newSingleThreadExecutor { r -> Thread(r, "miau-library").apply { priority = Thread.NORM_PRIORITY - 1 } }

    /** Categorías y lista de la Biblioteca, calculadas fuera del hilo de la interfaz. */
    override fun loadLibrary(done: (List<LibCategory>, List<AppV>) -> Unit) {
        if (isDestroyed) return
        libExec.execute {
            val all = repo.allApps()
            val out = ArrayList<LibCategory>()
            fun list(json: String) = runCatching { JSONArray(json).map(AppV::from) }.getOrDefault(emptyList())
            list(Core.suggestedJson(8)).takeIf { it.isNotEmpty() }?.let { out += LibCategory("suggested", "Sugerencias", it, LibCategory.Kind.SUGGESTED) }
            list(Core.recentJson(8)).takeIf { it.isNotEmpty() }?.let { out += LibCategory("recent", "Recientes", it, LibCategory.Kind.RECENT) }
            runCatching {
                val main = DrawerV.load(-1)
                for (t in main.tabs.filter { it.custom }) {
                    val apps = DrawerV.load(t.id).entries.flatMap { e -> when (e) { is DrawerItem.App -> listOf(e.app); is DrawerItem.Group -> e.g.apps } }
                    if (apps.isNotEmpty()) out += LibCategory("tab:${t.id}", t.name, apps, LibCategory.Kind.TAB, tabId = t.id)
                }
                for (e in main.entries) if (e is DrawerItem.Group && e.g.apps.isNotEmpty())
                    out += LibCategory("group:${e.g.id}", e.g.name, e.g.apps, LibCategory.Kind.GROUP, tabId = main.tab, groupId = e.g.id, color = e.g.color)
            }
            out += AppCategories.categorize(all, { key -> repo.catInfo(key) }, { key -> repo.manualCategory(key) })
            // Juegos sin categoría declarada: se detectan por su motor (una sola vez por versión).
            repo.scanGames { library.refresh() }
            // Íconos de las carpetas, ya pintados para cuando se abran.
            IconRenderer.prewarm(all.map { IconRenderer.keyOf(it) to repo.icon(it) }, (IconRenderer.baseSize * cfg.iconScale).toInt())
            root.post { done(out, all) }
        }
    }

    /** «Mover a categoría…»: lo que elijas manda sobre la clasificación automática. */
    private fun moveToCategory(a: AppV) {
        val names = listOf("Automática") + AppCategories.NAMES
        choose("Mover «${a.label}» a…", names) { i ->
            repo.setManualCategory(a.key, if (i == 0) null else names[i])
            library.refresh()
        }
    }

    override fun openCategory(cat: LibCategory, anchor: View) {
        dismissMenu()
        panel.open(FolderPanel.Spec(
            title = cat.name,
            color = cat.color,
            apps = cat.apps,
            makeIcon = { a -> appIcon(a, true).apply { setLabelStyle(11f.sp, 0xFFFFFFFF.toInt(), true) } },
            payloadFor = { a -> DragPayload.FromDrawer(a.key, mainTab) },
            onLaunch = { a, v -> launchApp(a, v) },
            onAppMenu = { v, a -> libraryAppMenu(v, a) },
            onStartDrag = { v, p -> panel.closeNow(); startDragFrom(v, p, null, ghost = false); pager.snapTo(home?.homePage ?: 0) },
            onRename = when (cat.kind) {
                LibCategory.Kind.TAB -> { n -> Edits.run(Edits.renameTab(cat.tabId!!, n)) }
                LibCategory.Kind.GROUP -> { n -> Edits.run(Edits.renameGroup(cat.tabId!!, cat.groupId!!, n)) }
                else -> null
            },
            onColor = if (cat.kind == LibCategory.Kind.GROUP) ({
                ColorPicker.show(this, "Color del grupo", cat.color ?: 0xFF5B7CFF.toInt()) { c -> Edits.run(Edits.groupColor(cat.tabId!!, cat.groupId!!, c)); panel.close() }
            }) else null,
            onReorder = when (cat.kind) {
                LibCategory.Kind.GROUP -> { order -> Edits.run(Edits.setGroupApps(cat.tabId!!, cat.groupId!!, order)) }
                LibCategory.Kind.TAB -> { order -> Edits.run(Edits.reorderDrawer(cat.tabId!!, order)) }
                else -> null
            },
            onClosed = { library.refresh() },
            onDragOut = { pager.snapTo(home?.homePage ?: 0) },
        ), anchor, cfg.folderColumns, Style.uiTypeface)
    }

    override fun categoryMenu(anchor: View, cat: LibCategory) {
        val actions = ArrayList<Action>()
        actions += Action("Abrir", glyph = Glyph.Kind.FOLDER) { openCategory(cat, anchor) }
        when (cat.kind) {
            LibCategory.Kind.TAB -> {
                actions += Action("Renombrar", glyph = Glyph.Kind.EDIT) { prompt("Renombrar categoría", cat.name) { n -> edit(Edits.renameTab(cat.tabId!!, n.trim())) } }
                actions += Action("Elegir apps", glyph = Glyph.Kind.APPS) {
                    chooseApps("Apps de «${cat.name}»", repo.allApps(), cat.apps.map { it.key }.toSet()) { keys -> edit(Edits.setTabApps(cat.tabId!!, keys)) }
                }
                actions += Action("Eliminar categoría", glyph = Glyph.Kind.TRASH, destructive = true) { edit(Edits.removeTab(cat.tabId!!)) }
            }
            LibCategory.Kind.GROUP -> {
                actions += Action("Renombrar", glyph = Glyph.Kind.EDIT) { prompt("Renombrar grupo", cat.name) { n -> edit(Edits.renameGroup(cat.tabId!!, cat.groupId!!, n.trim())) } }
                actions += Action("Color", glyph = Glyph.Kind.PALETTE) {
                    ColorPicker.show(this, "Color del grupo", cat.color ?: 0xFF5B7CFF.toInt()) { c -> edit(Edits.groupColor(cat.tabId!!, cat.groupId!!, c)) }
                }
                actions += Action("Desagrupar", glyph = Glyph.Kind.TRASH, destructive = true) { edit(Edits.removeGroup(cat.tabId!!, cat.groupId!!)) }
            }
            else -> actions += Action("Crear categoría propia", glyph = Glyph.Kind.PLUS) { newCategory() }
        }
        showMenu(anchor, actions)
    }

    override fun libraryMenu(anchor: View) = showMenu(anchor, listOf(
        Action("Nueva categoría propia", glyph = Glyph.Kind.PLUS) { newCategory() },
        Action("Apps ocultas", glyph = Glyph.Kind.HIDE) { showHiddenApps() },
        Action("Personalizar", glyph = Glyph.Kind.PALETTE) { customize.open() },
        Action("Gestor de APKs", glyph = Glyph.Kind.APPS) { openApkManager() },
        Action("Ajustes de MiauLauncher", glyph = Glyph.Kind.GEAR) { openSettings() },
    ), lift = false)

    private fun newCategory() = prompt("Nombre de la categoría", hint = "Por ejemplo: Escuela") { name ->
        val n = name.trim().ifEmpty { return@prompt }
        chooseApps("Apps de «$n»", repo.allApps(), emptySet()) { keys -> edit(Edits.addTab(n, keys)) }
    }

    override fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))
    override fun openApkManager() = startActivity(Intent(this, ApkManagerActivity::class.java))

    override fun showHiddenApps() {
        val hidden = hiddenApps()
        if (hidden.isEmpty()) return toast("No hay apps ocultas. Ocúltalas desde su menú (mantén presionada la app en la Biblioteca).")
        chooseApps("Apps ocultas (desmarca para mostrar)", hidden, hidden.map { it.key }.toSet()) { keep ->
            hidden.filter { it.key !in keep }.forEach { Edits.run(Edits.setHidden(it.key, false)) }
            reload()
        }
    }

    // =====================================================================
    // Spotlight (SpotlightHost)
    // =====================================================================

    override fun suggestions(): List<AppV> {
        val s = runCatching { JSONArray(Core.suggestedJson(4)).map(AppV::from) }.getOrDefault(emptyList())
        return s.ifEmpty { dockKeys().mapNotNull { k -> repo.allApps().firstOrNull { it.key == k } }.take(4) }
    }

    override fun search(q: String): List<AppV> = searchApps(q, 12)
    override fun launch(app: AppV, from: View) = launchApp(app, from)
    override fun appMenu(anchor: View, app: AppV) = libraryAppMenu(anchor, app)

    override fun webSearch(q: String) {
        val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(i) }.onFailure {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))) }
        }
    }

    // =====================================================================
    // Personalización (CustomizeHost)
    // =====================================================================

    override fun previewApps(): List<AppV> {
        val keys = dockKeys()
        val all = repo.allApps()
        val fromDock = keys.mapNotNull { k -> all.firstOrNull { it.key == k } }
        return (fromDock + all).distinctBy { it.key }.take(4)
    }

    private val applyLookRunnable = Runnable { reload() }

    override fun applyLook() {
        cfg.save()
        Style.update(cfg)
        IconRenderer.update(cfg)
        root.removeCallbacks(applyLookRunnable)
        root.postDelayed(applyLookRunnable, 40)
    }

    override fun pickGlassWallpaper() = pickGlass.launch("image/*")

    override fun requestWallpaperAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (Environment.isExternalStorageManager()) { Glass.reload(); toast("Ya tienes acceso; usando tu fondo actual"); return }
            dialog().setTitle("Desenfoque real del fondo")
                .setMessage("Desde Android 13 el fondo de pantalla solo se puede leer con «Acceso a todos los archivos». MiauLauncher lo usa únicamente para leer tu fondo y desenfocarlo; no lee ni sube tus archivos.\n\nSi prefieres no darlo, usa «Elegir fondo…».")
                .setPositiveButton("Permitir") { _, _ ->
                    val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                    runCatching { allFilesAccess.launch(i) }.onFailure { allFilesAccess.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                }
                .setNegativeButton("Cancelar", null).show()
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            storagePerm.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else Glass.reload()
    }

    override fun glassStatus(): String = when {
        Glass.hasBackdrop && Glass.canReadSystemWallpaper() -> "Usando tu fondo de pantalla actual (desenfoque real)."
        Glass.hasBackdrop -> "Usando el fondo que elegiste en MiauLauncher (desenfoque real)."
        else -> "Sin acceso al fondo: el cristal usa un velo translúcido. Elige un fondo o permite el acceso para el desenfoque real."
    }

    override fun openFullSettings() = openSettings()

    override fun switchStyle(toClassic: Boolean) {
        if (editing) exitEdit()
        if (toClassic) LookPreset.applyClassic(cfg.o) else LookPreset.apply(cfg.o)
        cfg.o.put("look_version", LookPreset.VERSION)
        applyLook()
    }

    private fun useGlassImage(uri: Uri) {
        bg.execute {
            val bmp = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                    val s = info.size; val max = 2400
                    if (s.width > max || s.height > max) {
                        val k = max.toFloat() / maxOf(s.width, s.height)
                        d.setTargetSize((s.width * k).toInt().coerceAtLeast(1), (s.height * k).toInt().coerceAtLeast(1))
                    }
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            runOnUiThread {
                if (bmp == null) toast("No se pudo leer la imagen")
                else Glass.useCustom(bmp, alsoSystem = true) { ok ->
                    toast(if (ok) "Fondo listo: el cristal ya lo desenfoca" else "Se usará para el cristal, pero no se pudo poner como fondo del sistema")
                    if (customize.isOpen) { customize.close(); customize.open() }
                }
            }
        }
    }

    // =====================================================================
    // Carpetas
    // =====================================================================

    private fun openFolder(f: ItemV.Folder, anchor: View?) {
        dismissMenu()
        panel.open(FolderPanel.Spec(
            title = f.name,
            color = f.color,
            apps = f.apps,
            makeIcon = { a -> appIcon(a, true) },
            payloadFor = { a -> DragPayload.FromFolder(f.id, a.key) },
            onLaunch = { a, v -> launchApp(a, v) },
            onAppMenu = { v, a -> appMenuFull(v, a, Origin.Folder(f.id)) },
            onStartDrag = { v, p -> startDragFrom(v, p, null, ghost = false) },
            onRename = { n -> Edits.run(Edits.renameFolder(f.id, n)) },
            onColor = { ColorPicker.show(this, "Color de carpeta", f.color ?: 0xFF5B7CFF.toInt()) { c -> Edits.run(Edits.folderColor(f.id, c)); panel.close() } },
            onReorder = { order -> Edits.run(Edits.reorderFolder(f.id, order)) },
            onClosed = { reload() },
        ), anchor, cfg.folderColumns, Style.uiTypeface)
    }

    private fun folderMenu(v: View, f: ItemV.Folder, page: Int, p: PlacedV) = showMenu(v, listOf(
        Action("Abrir", glyph = Glyph.Kind.FOLDER) { openFolder(f, v) },
        Action("Renombrar", glyph = Glyph.Kind.EDIT) { prompt("Renombrar carpeta", f.name) { n -> edit(Edits.renameFolder(f.id, n.trim())) } },
        Action("Color", glyph = Glyph.Kind.PALETTE) { ColorPicker.show(this, "Color de carpeta", f.color ?: 0xFF5B7CFF.toInt()) { c -> edit(Edits.folderColor(f.id, c)) } },
        Action("Quitar carpeta", glyph = Glyph.Kind.TRASH, destructive = true) { edit(Edits.remove(page, p.x, p.y)) },
    ))

    // =====================================================================
    // Menús Haptic Touch
    // =====================================================================

    private sealed class Origin {
        data class Drawer(val tab: TabV) : Origin()
        object Library : Origin()
        data class Home(val page: Int, val x: Int, val y: Int) : Origin()
        data class Dock(val index: Int) : Origin()
        data class Folder(val id: Long) : Origin()
        data class Group(val tab: Long, val id: Long) : Origin()
    }

    private fun dockKeys() = (home?.dock ?: emptyList()).mapNotNull { (it as? ItemV.App)?.app?.key }

    private fun currentHomePage() = pager.currentPage.takeIf { it < pages.size } ?: home?.homePage ?: 0

    private fun dismissMenu() {
        menu?.dismissNow(); menu = null
        menuPopup?.dismiss(); menuPopup = null
    }

    /**
     * Menú contextual según el estilo:
     *  - interacción iOS → Haptic Touch (desenfoque y elemento levantado);
     *  - clásico con cristal → el mismo panel de cristal, sin desenfoque ni levantar;
     *  - clásico puro → el menú flotante de la 0.2.
     */
    private fun showMenu(anchor: View, actions: List<Action>, header: List<Action> = emptyList(), lift: Boolean = true) {
        dismissMenu()
        if (cfg.haptics) anchor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        when {
            Style.iosMotion -> menu = HapticMenu.show(root, backdrop("menu${menuSeq++}"), anchor, actions, header, lift) { menu = null }
            Style.glassOn -> menu = HapticMenu.show(root, backdrop("dim:menu${menuSeq++}"), anchor, actions, header, false) { menu = null }
            else -> menuPopup = ActionMenu.show(anchor, actions, header).apply { setOnDismissListener { menuPopup = null } }
        }
    }

    private fun appMenuFull(anchor: View, a: AppV, origin: Origin) {
        if (editing && origin !is Origin.Drawer && origin !is Origin.Library) return
        val shortcuts = repo.shortcuts(a.pkg).map { s ->
            Action(s.shortLabel?.toString() ?: "", repo.shortcutIcon(s)) { repo.startShortcut(s, anchor) }
        }
        val actions = ArrayList<Action>()
        when (origin) {
            is Origin.Drawer, Origin.Library -> {
                actions += Action("Añadir a la pantalla de inicio", glyph = Glyph.Kind.PLUS) { popAtNext(Edits.run(Edits.addApp(a.key, currentHomePage()))); reload() }
                actions += Action("Añadir al dock", glyph = Glyph.Kind.DOCK) {
                    val keys = dockKeys().filter { it != a.key } + a.key
                    if (keys.size > cfg.dockSlots.coerceAtMost(maxDock)) toast("El dock está lleno") else edit(Edits.setDock(keys))
                }
            }
            is Origin.Home, is Origin.Dock -> if (Style.iosMotion) actions += Action("Editar pantalla de inicio", glyph = Glyph.Kind.GRID) { enterEdit() }
            else -> {}
        }
        if (origin == Origin.Library) actions += Action("Mover a categoría…", glyph = Glyph.Kind.FOLDER) { moveToCategory(a) }
        actions += Action("Editar nombre e ícono", glyph = Glyph.Kind.EDIT) { editApp(a) }
        actions += if (a.locked) Action("Quitar bloqueo", glyph = Glyph.Kind.UNLOCK) {
            AppLock.prompt(this, "Quitar bloqueo de ${a.label}", onOk = { edit(Edits.setLocked(a.key, false)) }, onCancel = {})
        } else Action("Bloquear con huella", glyph = Glyph.Kind.LOCK) { lockApp(a) }
        actions += Action("Información de la app", glyph = Glyph.Kind.INFO) { repo.appInfo(a) }
        when (origin) {
            is Origin.Drawer -> {
                actions += if (origin.tab.custom) Action("Quitar de «${origin.tab.name}»", glyph = Glyph.Kind.MINUS) { edit(Edits.removeFromTab(origin.tab.id, a.key)) }
                else Action("Ocultar del cajón", glyph = Glyph.Kind.HIDE) { edit(Edits.setHidden(a.key, true)) }
            }
            Origin.Library -> actions += Action("Ocultar de la Biblioteca", glyph = Glyph.Kind.HIDE) { edit(Edits.setHidden(a.key, true)) }
            is Origin.Home -> actions += Action("Quitar de inicio", glyph = Glyph.Kind.MINUS, destructive = true) { edit(Edits.remove(origin.page, origin.x, origin.y)) }
            is Origin.Dock -> actions += Action("Quitar del dock", glyph = Glyph.Kind.MINUS, destructive = true) { edit(Edits.setDock(dockKeys().filterIndexed { i, _ -> i != origin.index })) }
            is Origin.Folder -> actions += Action("Sacar de la carpeta", glyph = Glyph.Kind.MINUS) {
                panel.close()
                Edits.run(Edits.removeFromFolder(origin.id, a.key))
                popAtNext(Edits.run(Edits.addApp(a.key, currentHomePage()))); reload()
            }
            is Origin.Group -> actions += Action("Sacar del grupo", glyph = Glyph.Kind.MINUS) {
                panel.close()
                Edits.run(Edits.removeFromGroup(origin.tab, origin.id, a.key)); drawer.refresh()
            }
        }
        actions += Action("Desinstalar", glyph = Glyph.Kind.TRASH, destructive = true) { uninstall(a) }
        showMenu(anchor, actions, shortcuts)
    }

    // =====================================================================
    // Cajón clásico (DrawerHost)
    // =====================================================================

    override val allowTabSwipe get() = classic && !cfg.pagerDrawer && cfg.drawerDir < 2

    override fun startDrag(view: View, payload: DragPayload) = startDragFrom(view, payload, null, keepMenu = !Style.iosMotion)

    override fun dragToHome() {
        dismissMenu()
        if (cfg.pagerDrawer) pager.snapTo(home?.homePage ?: 0) else sheet.close()
    }

    override fun pullDown() {
        val a = cfg.swipeDown
        if (a == "drawer" || a == "search" || a == "none") expandNotifications() else gesture(a)
    }

    override fun drawerAppMenu(anchor: View, app: AppV, tab: TabV) = appMenuFull(anchor, app, Origin.Drawer(tab))

    override fun drawerGroupMenu(anchor: View, group: GroupV, tab: Long) = showMenu(anchor, listOf(
        Action("Abrir", glyph = Glyph.Kind.FOLDER) { openGroup(group, tab, anchor) },
        Action("Renombrar", glyph = Glyph.Kind.EDIT) { prompt("Renombrar grupo", group.name) { edit(Edits.renameGroup(tab, group.id, it.trim())) } },
        Action("Color", glyph = Glyph.Kind.PALETTE) { ColorPicker.show(this, "Color del grupo", group.color ?: cfg.folderBg) { c -> edit(Edits.groupColor(tab, group.id, c)) } },
        Action("Desagrupar", glyph = Glyph.Kind.TRASH, destructive = true) { edit(Edits.removeGroup(tab, group.id)) },
    ))

    override fun openGroup(group: GroupV, tab: Long, anchor: View?) {
        dismissMenu()
        panel.open(FolderPanel.Spec(
            title = group.name,
            color = group.color,
            apps = group.apps,
            makeIcon = { a -> appIcon(a, true) },
            payloadFor = { a -> DragPayload.FromGroup(tab, group.id, a.key) },
            onLaunch = { a, v -> launchApp(a, v) },
            onAppMenu = { v, a -> appMenuFull(v, a, Origin.Group(tab, group.id)) },
            onStartDrag = { v, p -> startDragFrom(v, p, null, ghost = false) },
            onRename = { n -> Edits.run(Edits.renameGroup(tab, group.id, n)) },
            onColor = { ColorPicker.show(this, "Color del grupo", group.color ?: cfg.folderBg) { c -> Edits.run(Edits.groupColor(tab, group.id, c)); panel.close(); drawer.refresh() } },
            onReorder = { order -> Edits.run(Edits.setGroupApps(tab, group.id, order)) },
            onClosed = { drawer.refresh() },
        ), anchor, cfg.folderColumns, Style.uiTypeface)
    }

    /** Menú del escritorio de la 0.2 (clásico sin interacción iOS). */
    private fun homeMenu(cl: CellLayout) {
        val page = cl.pageIndex
        val opts = listOf(
            "Añadir widget", "Acceso directo a un archivo", "Acceso directo a una carpeta",
            "Nueva página", "Eliminar esta página", "Usar como página principal",
            "Fondo de pantalla", "Personalizar", "Google Home", "Gestor de APKs", "Ajustes de MiauLauncher",
        )
        choose("Escritorio", opts) { i ->
            when (i) {
                0 -> widgets.showPicker()
                1 -> pickFile.launch(arrayOf("*/*"))
                2 -> pickFolder.launch(null)
                3 -> { edit(Edits.addPage(page + 1)); pager.snapTo(page + 1) }
                4 -> {
                    val r = Edits.run(Edits.removePage(page))
                    if (!r.ok) toast(r.error ?: "") else widgets.release(r.removedWidgets)
                    reload()
                }
                5 -> edit(Edits.setHomePage(page))
                6 -> runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Fondo de pantalla")) }
                7 -> customize.open()
                8 -> showHomePanel()
                9 -> openApkManager()
                10 -> openSettings()
            }
        }
    }

    /** Cambiar el tamaño de un widget con deslizadores (clásico; en iOS se usa el tirador). */
    private fun resizeWidget(page: Int, p: PlacedV) {
        val h = home ?: return
        val label = TextView(this).apply { textSize = 18f; gravity = Gravity.CENTER }
        var w = p.w; var hh = p.h
        fun upd() { label.text = "$w × $hh celdas" }
        fun bar(max: Int, value: Int, set: (Int) -> Unit) = SeekBar(this).apply {
            this.max = max - 1; progress = value - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) { set(v + 1); upd() }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        upd()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(24.dp, 12.dp, 24.dp, 0)
            addView(label)
            addView(TextView(context).apply { text = "Ancho" }); addView(bar(h.cols, w) { w = it })
            addView(TextView(context).apply { text = "Alto" }); addView(bar(h.rows, hh) { hh = it })
        }
        dialog().setTitle("Tamaño del widget").setView(col)
            .setPositiveButton("Aplicar") { _, _ -> edit(Edits.resize(page, p.x, p.y, w, hh)) }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun uninstall(a: AppV) {
        runCatching { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}"))) }
    }

    private fun popAtNext(r: EditRes) {
        if (r.ok && r.page != null && r.x != null && r.y != null) popAt = Triple(r.page, r.x, r.y)
    }

    private fun lockApp(a: AppV) {
        if (!AppLock.canLock(this)) {
            dialog().setTitle("Primero elige cómo desbloquear")
                .setMessage("No hay huella registrada ni contraseña, PIN o patrón de MiauLauncher. Crea uno para poder bloquear apps.")
                .setItems(AppLock.KINDS.map { it.second }.toTypedArray()) { _, i ->
                    AppLock.change(this, AppLock.KINDS[i].first) { ok -> if (ok) edit(Edits.setLocked(a.key, true)) }
                }.setNegativeButton("Cancelar", null).show()
            return
        }
        edit(Edits.setLocked(a.key, true))
        if (MiauAccessibility.instance == null) toast("Tip: activa el bloqueo reforzado en Ajustes para cubrir notificaciones y recientes")
    }

    private fun editApp(a: AppV) {
        val preview = ImageView(this).apply { setImageDrawable(repo.icon(a)) }
        val name = EditText(this).apply { setText(a.label); hint = a.originalLabel; setSingleLine() }
        fun btn(t: String, f: () -> Unit) = TextView(this).apply {
            text = t; textSize = 15f; setPadding(4.dp, 12.dp, 4.dp, 12.dp); setTextColor(0xFF0A84FF.toInt()); setOnClickListener { f() }
        }
        lateinit var dlg: android.app.AlertDialog
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dp, 12.dp, 24.dp, 0)
            addView(preview, LinearLayout.LayoutParams(64.dp, 64.dp).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = 8.dp })
            addView(name)
            addView(btn("Elegir imagen de la galería…") { pendingIconKey = a.key; dlg.dismiss(); pickIcon.launch("image/*") })
            addView(btn("Usar el ícono de otra app…") {
                dlg.dismiss()
                val all = repo.allApps()
                choose("Ícono de…", all.map { it.label }) { i -> iconFromApp(a.key, all[i]) }
            })
            addView(btn("Restaurar ícono original") { dlg.dismiss(); edit(Edits.setIcon(a.key, null)) })
        }
        dlg = dialog().setTitle("Personalizar (solo visual)").setView(col)
            .setPositiveButton("Guardar") { _, _ ->
                val n = name.text.toString().trim()
                edit(Edits.setLabel(a.key, n.takeIf { it.isNotEmpty() && it != a.originalLabel }))
            }
            .setNeutralButton("Restablecer todo") { _, _ -> edit(Edits.resetApp(a.key)) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun storeIcon(key: String, bmp: Bitmap) {
        val f = File(File(filesDir, "icons").apply { mkdirs() }, "${key.hashCode().toUInt()}-${System.currentTimeMillis()}.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        edit(Edits.setIcon(key, f.absolutePath))
        // Borra los íconos propios que ya no usa ninguna app (se quedaban para siempre, también en el respaldo).
        if (!bg.isShutdown) bg.execute {
            val used = (repo.allApps() + hiddenApps()).mapNotNull { it.iconPath }.toSet()
            f.parentFile?.listFiles()?.filter { it.absolutePath !in used && System.currentTimeMillis() - it.lastModified() > 60_000 }?.forEach { it.delete() }
        }
    }

    private fun saveCustomIcon(uri: Uri) {
        val key = pendingIconKey ?: return
        pendingIconKey = null
        bg.execute {
            val bmp = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                    val s = info.size; val max = 256
                    if (s.width > max || s.height > max) {
                        val k = max.toFloat() / maxOf(s.width, s.height)
                        d.setTargetSize((s.width * k).toInt().coerceAtLeast(1), (s.height * k).toInt().coerceAtLeast(1))
                    }
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            runOnUiThread { if (bmp != null) storeIcon(key, bmp) else toast("No se pudo leer la imagen") }
        }
    }

    private fun iconFromApp(key: String, other: AppV) {
        val d = repo.originalIcon(other.key) ?: repo.icon(other)
        storeIcon(key, d.toBitmap(192, 192))
    }

    // =====================================================================
    // Arrastrar y soltar
    // =====================================================================

    /** Sombra del arrastre: el ícono "levantado" un 8 % más grande, sin nombre. */
    private class LiftShadow(private val bmp: Bitmap) : View.DragShadowBuilder() {
        private val k = 1.08f
        override fun onProvideShadowMetrics(size: Point, touch: Point) {
            size.set((bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1))
            touch.set(size.x / 2, size.y / 2)
        }
        override fun onDrawShadow(c: Canvas) { c.scale(k, k); c.drawBitmap(bmp, 0f, 0f, null) }
    }

    private fun startDragFrom(v: View, payload: DragPayload, origin: Triple<Int, Int, Int>?, ghost: Boolean = true, keepMenu: Boolean = false) {
        if (!keepMenu) dismissMenu()
        if (!editing && Style.iosMotion && (origin != null || payload is DragPayload.FromDrawer)) enterEdit()
        dragOrigin = origin
        currentDrag = payload
        dragKey = v.getTag(R.id.cell_key) as? String
        val bmp = runCatching { if (v is AppIconView) v.renderIcon() else v.drawToBitmap() }.getOrNull()
        val shadow = bmp?.let { LiftShadow(it) } ?: View.DragShadowBuilder(v)
        if (!v.startDragAndDrop(ClipData.newPlainText("miau", ""), shadow, payload, View.DRAG_FLAG_OPAQUE)) {
            // El sistema rechazó el arrastre (vista ya no visible, etc.): no dejar nada a medias.
            currentDrag = null; dragOrigin = null; dragKey = null
            sanitizeFocus()
            return
        }
        if (ghost) {
            dragView = v
            Motion.fade(v, 0f, Motion.STIFFNESS_TOUCH)
        }
    }

    private fun dragFinished() {
        sanitizeFocus()
        dragView?.let { Motion.fade(it, 1f) }
        dragView = null
        currentDrag = null
        dragOrigin = null
        dragKey = null
        pager.dragEnded()
        resetDockPreview()
    }

    private fun occupant(page: Int, x: Int, y: Int): PlacedV? =
        home?.pages?.getOrNull(page)?.firstOrNull { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }

    /** Antes de recargar tras soltar: el elemento soltado no se desliza, los demás siguen desde donde se ven. */
    private fun prepareDropAnimation() {
        pages.forEach { it.captureVisual(); it.forget(dragKey) }
        dock.captureVisual(); dock.forget(dragKey)
        (currentDrag?.key)?.let { k -> pages.forEach { it.forget("a:$k") }; dock.forget("d:$k") }
    }

    private fun handleDrop(page: Int, x: Int, y: Int, p: DragPayload, center: Boolean) {
        prepareDropAnimation()
        val occ = occupant(page, x, y)
        val canGroup = center && (occ?.item is ItemV.App || occ?.item is ItemV.Folder)
        val r: EditRes? = when (p) {
            is DragPayload.FromHome -> when {
                p.page == page && p.x == x && p.y == y -> null
                canGroup && p.key != null && !(occ!!.x == p.x && occ.y == p.y && page == p.page) -> Edits.run(Edits.dropOnto(p.page, p.x, p.y, page, occ.x, occ.y))
                else -> Edits.run(Edits.move(p.page, p.x, p.y, page, x, y))
            }
            is DragPayload.FromDrawer -> p.key?.let { dropKey(it, page, x, y, occ, canGroup) } ?: run { toast("Los grupos viven en la Biblioteca"); null }
            is DragPayload.FromGroup -> dropKey(p.key, page, x, y, occ, canGroup)
            is DragPayload.FromDock -> dropKey(p.key, page, x, y, occ, canGroup).also { res ->
                if (res.ok) Edits.run(Edits.setDock(dockKeys().filterIndexed { i, _ -> i != p.index }))
            }
            is DragPayload.FromFolder -> {
                val folderTarget = (occ?.item as? ItemV.Folder)?.id
                if (folderTarget == p.folderId) null
                else {
                    Edits.run(Edits.removeFromFolder(p.folderId, p.key))
                    reloadModelOnly()
                    dropKey(p.key, page, x, y, occupant(page, x, y), canGroup)
                }
            }
        }
        if (r != null && !r.ok) toast(r.error ?: "No se pudo mover")
        else if (r != null && occupant(page, x, y)?.item !is ItemV.Folder) popAt = Triple(page, x, y)
        reload()
    }

    private fun reloadModelOnly() { home = HomeV.load() }

    private fun dropKey(key: String, page: Int, x: Int, y: Int, occ: PlacedV?, canGroup: Boolean): EditRes {
        if (occ == null) return Edits.run(Edits.addApp(key, page, x, y))
        if (canGroup) {
            val f = occ.item
            if (f is ItemV.Folder) return Edits.run(Edits.addToFolder(f.id, key))
            val placed = Edits.run(Edits.addApp(key, page))
            if (placed.ok && placed.page != null) return Edits.run(Edits.dropOnto(placed.page, placed.x!!, placed.y!!, page, occ.x, occ.y))
            return placed
        }
        return EditRes(false, "Ese espacio está ocupado", null, null, null, null, emptyList())
    }

    /** Los íconos del dock se apartan en vivo (con resorte) para hacer espacio. */
    private fun dockPreview(target: Int) {
        val p = currentDrag ?: return
        val from = (p as? DragPayload.FromDock)?.index
        val full = from == null && dockKeys().size >= cfg.dockSlots.coerceAtMost(maxDock)
        val cw = dock.cellW
        for (i in 0 until dock.childCount) {
            val v = dock.getChildAt(i)
            val idx = (v.layoutParams as CellLayout.LP).cx
            val newIdx = when {
                from != null && idx == from -> idx
                from != null && from < target && idx in (from + 1)..target -> idx - 1
                from != null && from > target && idx in target until from -> idx + 1
                from == null && !full && idx >= target -> idx + 1
                else -> idx
            }
            Motion.spring(v, DynamicAnimation.TRANSLATION_X, (newIdx - idx) * cw)
        }
    }

    private fun resetDockPreview() {
        for (i in 0 until dock.childCount) Motion.spring(dock.getChildAt(i), DynamicAnimation.TRANSLATION_X, 0f)
    }

    private fun handleDockDrop(index: Int, p: DragPayload) {
        prepareDropAnimation()
        val keys = dockKeys().toMutableList()
        val key = p.key ?: return toast("Solo apps en el dock")
        val max = cfg.dockSlots.coerceAtMost(maxDock)
        when (p) {
            is DragPayload.FromDock -> { keys.removeAt(p.index); keys.add(index.coerceAtMost(keys.size), key) }
            is DragPayload.FromHome -> {
                keys.remove(key); keys.add(index.coerceAtMost(keys.size), key)
                if (keys.size <= max) Edits.run(Edits.remove(p.page, p.x, p.y))
            }
            is DragPayload.FromFolder -> {
                keys.remove(key); keys.add(index.coerceAtMost(keys.size), key)
                if (keys.size <= max) Edits.run(Edits.removeFromFolder(p.folderId, key))
            }
            else -> { keys.remove(key); keys.add(index.coerceAtMost(keys.size), key) }
        }
        if (keys.size > max) toast("El dock está lleno")
        else { popAt = Triple(DOCK, keys.indexOf(key), 0); edit(Edits.setDock(keys)) }
    }

    // =====================================================================
    // Widgets y archivos
    // =====================================================================

    private fun addWidget(kind: JSONObject, w: Int, h: Int) {
        val r = Edits.run(Edits.addWidget(kind, currentHomePage(), w, h))
        if (!r.ok) {
            if (kind.optString("type") == "android") widgets.release(listOf(kind.getInt("app_widget_id")))
            toast(r.error ?: "No se pudo añadir el widget")
        } else {
            popAtNext(r)
        }
        reload()
        // Después de recargar: si se añadió una página, recargar reinicia el paginador.
        if (r.ok && r.page != null && r.page != pager.currentPage) pager.snapTo(r.page)
    }

    private fun widgetMenu(page: Int, p: PlacedV, w: ItemV.Widget) {
        if (editing) return
        val anchor = pages.getOrNull(page)?.childAt(p.x, p.y) ?: return
        val actions = mutableListOf<Action>()
        if (w.kindType.startsWith("home")) actions += Action("Conectar Google Home", glyph = Glyph.Kind.HOME) { HomeBridges.bridge.connect(force = true) }
        if (w.kindType == "clock") actions += Action("Cambiar estilo de reloj", glyph = Glyph.Kind.EDIT) {
            val analog = w.kind.optString("style") != "analog"
            val r = Edits.run(Edits.remove(page, p.x, p.y))
            if (r.ok) Edits.run(Edits.addWidget(JSONObject().put("type", "clock").put("style", if (analog) "analog" else "digital"), page, p.w, p.h))
            reload()
        }
        if (Style.iosMotion) actions += Action("Editar pantalla de inicio", glyph = Glyph.Kind.GRID) { enterEdit() }
        else actions += Action("Cambiar tamaño", glyph = Glyph.Kind.RESIZE) { resizeWidget(page, p) }
        actions += Action("Quitar widget", glyph = Glyph.Kind.TRASH, destructive = true) {
            val r = Edits.run(Edits.remove(page, p.x, p.y))
            widgets.release(r.removedWidgets); reload()
        }
        showMenu(anchor, actions)
    }

    private fun addFileShortcut(uri: Uri, folder: Boolean) {
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val target = if (folder) DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)) else uri
        val name = if (folder) DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').substringAfterLast('/').ifEmpty { "Carpeta" }
        else displayName(uri) ?: "Archivo"
        val mime = if (folder) DocumentsContract.Document.MIME_TYPE_DIR else contentResolver.getType(uri) ?: "*/*"
        val r = Edits.run(Edits.addFile(target.toString(), name, mime, currentHomePage()))
        if (!r.ok) toast(r.error ?: "") else popAtNext(r)
        reload()
    }

    private fun openFile(f: ItemV.FileItem, chooser: Boolean = false) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(f.uri), f.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(if (chooser) Intent.createChooser(i, "Abrir con") else i)
        } catch (e: Exception) {
            runCatching { startActivity(Intent.createChooser(i, "Abrir con")) }.onFailure { toast("No hay una app para abrir «${f.name}»") }
        }
    }

    private fun loadThumb(v: AppIconView, f: ItemV.FileItem) {
        if (!(f.mime.startsWith("image/") || f.mime.startsWith("video/"))) return
        fun show(b: Bitmap) { v.fullBleed = true; v.icon = BitmapDrawable(resources, b); v.fileBadge = null }
        thumbs.get(f.id)?.let { return show(it) } // sin parpadeo ni lectura de disco en cada recarga
        bg.execute {
            val bmp = runCatching { contentResolver.loadThumbnail(Uri.parse(f.uri), Size(256, 256), null) }.getOrNull()
            if (bmp != null) runOnUiThread { thumbs.put(f.id, bmp); show(bmp) }
        }
    }
    private val thumbs = android.util.LruCache<Long, Bitmap>(40)

    private fun showHomePanel() {
        val bridge = HomeBridges.bridge
        if (bridge.available && bridge.devices.isEmpty()) bridge.connect()
        val content = HomeDevicesWidget(this, null)
        val box = FrameLayout(this).apply { setPadding(12.dp, 12.dp, 12.dp, 0); addView(content, FrameLayout.LayoutParams(-1, 420.dp)) }
        dialog().setTitle("Google Home").setView(box)
            .setPositiveButton("Añadir al escritorio") { _, _ -> addWidget(JSONObject().put("type", "home_devices"), 4, 3) }
            .setNeutralButton("Reconectar") { _, _ -> bridge.connect(force = true) }
            .setNegativeButton("Cerrar", null).show()
    }

    private fun edit(o: JSONObject) {
        val r = Edits.run(o)
        if (!r.ok) toast(r.error ?: "No se pudo")
        reload()
    }

    companion object {
        const val DOCK = -1
    }
}
