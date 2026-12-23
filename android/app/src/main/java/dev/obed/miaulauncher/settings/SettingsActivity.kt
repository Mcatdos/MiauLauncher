package dev.obed.miaulauncher.settings

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import dev.obed.miaulauncher.Cfg
import dev.obed.miaulauncher.Core
import dev.obed.miaulauncher.MiauApp
import dev.obed.miaulauncher.BuildConfig
import dev.obed.miaulauncher.apk.ApkManagerActivity
import dev.obed.miaulauncher.apk.Updater
import dev.obed.miaulauncher.choose
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.home.HomeBridges
import dev.obed.miaulauncher.lock.AppLock
import dev.obed.miaulauncher.lock.MiauAccessibility
import dev.obed.miaulauncher.notif.NotifStore
import dev.obed.miaulauncher.prompt
import dev.obed.miaulauncher.rounded
import dev.obed.miaulauncher.sp
import dev.obed.miaulauncher.dialog
import dev.obed.miaulauncher.displayName
import dev.obed.miaulauncher.toast
import dev.obed.miaulauncher.ui.AppIconView
import dev.obed.miaulauncher.ui.ColorPicker
import dev.obed.miaulauncher.ui.Fonts
import dev.obed.miaulauncher.ui.Style
import org.json.JSONObject
import java.io.File
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Ajustes generados desde la configuración guardada en Rust. Cada cambio se aplica al instante. */
class SettingsActivity : ComponentActivity() {
    private lateinit var cfg: Cfg
    private lateinit var col: LinearLayout
    private lateinit var scroll: ScrollView
    private val previews = ArrayList<AppIconView>()
    private var fontTarget = "label"

    private val pickFont = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::importFont) }
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@registerForActivityResult
        val ok = runCatching { contentResolver.openOutputStream(uri)!!.use { Backup.export(this, it) } }
        toast(if (ok.isSuccess) "Respaldo guardado ✓" else "No se pudo guardar: ${ok.exceptionOrNull()?.message}")
    }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        dialog().setTitle("¿Restaurar este respaldo?")
            .setMessage("Se reemplazan tu configuración, escritorio, carpetas e íconos actuales y MiauLauncher se reinicia. Tu contraseña, PIN o patrón de bloqueo no cambian.\n\nSi no estás seguro, exporta primero un respaldo de lo que tienes ahora.")
            .setPositiveButton("Restaurar") { _, _ ->
                val err = runCatching { contentResolver.openInputStream(uri)!!.use { Backup.import(this, it) } }
                    .getOrElse { "No se pudo leer el archivo: ${it.message}" }
                if (err != null) toast(err)
            }.setNegativeButton("Cancelar", null).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dp, 24.dp, 20.dp, 64.dp) }
        scroll = ScrollView(this).apply { addView(col); fitsSystemWindows = true }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    private fun rebuild() {
        val y = scroll.scrollY
        cfg = Cfg.load()
        Style.update(cfg)
        col.removeAllViews(); previews.clear()
        build()
        scroll.post { scroll.scrollTo(0, y) }
    }

    /** Vista previa en vivo sin escribir a disco (para sliders). */
    private fun preview() {
        Style.update(cfg)
        dev.obed.miaulauncher.ui.IconRenderer.update(cfg)
        previews.forEach { it.setLabelStyle(cfg.labelSizeSp.sp, Color.WHITE, cfg.labelShadow); it.invalidate() }
    }

    private fun changed(rebuild: Boolean = false) {
        if (!cfg.save()) { toast("No se pudo guardar"); return }
        preview()
        if (rebuild) rebuild()
    }

    private fun build() {
        title("MiauLauncher")

        // ---------------- Estilo ----------------
        section("Estilo")
        val styles = listOf("iOS 27 (cristal espacial)", "Clásico (como la 0.2)")
        choice("Estilo del launcher", styles[if (cfg.uiStyle == "classic") 1 else 0], styles) { i, _ ->
            if (i == 1) dev.obed.miaulauncher.LookPreset.applyClassic(cfg.o) else dev.obed.miaulauncher.LookPreset.apply(cfg.o)
            changed(rebuild = true)
        }
        if (cfg.uiStyle == "classic") {
            toggle("classic_glass", "Cristal en dock, carpetas, cajón y menús")
            toggle("classic_ios_motion", "Interacción iOS (Haptic Touch, modo edición, Spotlight)")
        }
        toggle("blur_content", "Desenfocar los íconos detrás de los menús (más fluido si lo apagas)")

        if (cfg.uiStyle == "classic") {
            // ---------------- Íconos ----------------
            section("Íconos")
            shapePreview()
            choice("Forma", currentPresetName(), listOf("Del sistema") + Style.PRESETS.map { it.first } + "Personalizada") { i, _ ->
                if (i == 0) cfg.o.put("icon_shape", "system")
                else if (i <= Style.PRESETS.size) {
                    val (_, r, e) = Style.PRESETS[i - 1]
                    cfg.o.put("icon_shape", "custom")
                    cfg.o.put("shape_tl", r[0].toDouble()); cfg.o.put("shape_tr", r[1].toDouble())
                    cfg.o.put("shape_br", r[2].toDouble()); cfg.o.put("shape_bl", r[3].toDouble())
                    cfg.o.put("shape_exponent", e.toDouble())
                } else cfg.o.put("icon_shape", "custom")
                changed(rebuild = true)
            }
            if (cfg.iconShape != "system") {
                note("Ajusta la forma a tu gusto. Cambia en vivo arriba.", small = true)
                floatSlider("shape_all", "Redondez general", 0f, 0.5f, 0.01f, percentOf = 0.5f,
                    get = { cfg.shapeRadii.average().toFloat() },
                    set = { v -> listOf("shape_tl", "shape_tr", "shape_br", "shape_bl").forEach { k -> cfg.o.put(k, v.toDouble()) } },
                    live = true, rebuildAfter = true)
                // Curvatura: escala logarítmica de 0.4 (cóncava) a 8 (casi recta).
                val (row, value) = rowText("Curvatura de esquinas", curvName(cfg.shapeExponent))
                col.addView(row)
                col.addView(SeekBar(this).apply {
                    max = 100; progress = (ln(cfg.shapeExponent / 0.4f) / ln(20f) * 100).roundToInt().coerceIn(0, 100)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                            if (!u) return
                            val e = 0.4f * 20f.pow(p / 100f)
                            value.text = curvName(e); cfg.o.put("shape_exponent", e.toDouble()); preview()
                        }
                        override fun onStartTrackingTouch(s: SeekBar?) {}
                        override fun onStopTrackingTouch(s: SeekBar?) = changed()
                    })
                })
                sub("Esquinas individuales")
                floatSlider("shape_tl", "↖ Superior izquierda", 0f, 0.5f, 0.01f, percentOf = 0.5f, live = true)
                floatSlider("shape_tr", "↗ Superior derecha", 0f, 0.5f, 0.01f, percentOf = 0.5f, live = true)
                floatSlider("shape_br", "↘ Inferior derecha", 0f, 0.5f, 0.01f, percentOf = 0.5f, live = true)
                floatSlider("shape_bl", "↙ Inferior izquierda", 0f, 0.5f, 0.01f, percentOf = 0.5f, live = true)
                floatSlider("icon_inner_scale", "Zoom del dibujo dentro de la forma", 0.7f, 1.3f, 0.01f, percentOf = 1f, live = true)
                toggle("icon_force_shape", "Forzar la forma en íconos antiguos", live = true)
                color("icon_bg_color", "Fondo para íconos antiguos")
                floatSlider("icon_outline_width", "Contorno (grosor)", 0f, 4f, 0.25f, live = true)
                color("icon_outline_color", "Color del contorno")
                toggle("icon_shadow", "Sombra bajo los íconos", live = true)
            }
            intSlider("icon_size_pct", "Tamaño en el escritorio (%)", 50, 150)
            intSlider("drawer_icon_size_pct", "Tamaño en el cajón (%)", 50, 150)

            // ---------------- Cajón ----------------
            section("Cajón de apps")
            choice("Desde dónde se abre", cfg.drawerMode, listOf(
                "bottom" to "Desde abajo (deslizar arriba)", "top" to "Desde arriba (deslizar abajo)",
                "left" to "Desde la izquierda (desde la 1.ª página)", "right" to "Desde la derecha (desde la última página)",
                "pager" to "Como página lateral (scroll infinito)"), "drawer_mode")
            choice("Animación al abrir", cfg.drawerOpenAnim, listOf(
                "slide" to "Deslizar", "zoom" to "Zoom", "reveal" to "Círculo que se expande", "fade" to "Desvanecer", "pop" to "Rebote"), "drawer_open_anim")
            toggle("drawer_depth", "Efecto profundidad (el escritorio se aleja)")
            toggle("drawer_stagger", "Aparición escalonada de íconos")
            toggle("drawer_blur", "Desenfocar el fondo (si tu teléfono lo permite)")
            intSlider("drawer_cols", "Columnas", 3, 8)
            floatSlider("drawer_row_spacing", "Espacio entre filas", 0f, 32f, 1f)
            floatSlider("drawer_padding", "Margen lateral", 0f, 32f, 1f)
            floatSlider("drawer_corner_radius", "Redondeo de esquinas del cajón", 0f, 48f, 1f)
            color("drawer_bg", "Fondo del cajón")
            color("drawer_label_color", "Color de nombres en el cajón")
            color("drawer_text_color", "Color de textos del cajón")
            toggle("show_labels_drawer", "Nombres en el cajón")
            toggle("show_search_bar", "Barra de búsqueda")
            choice("Posición del buscador", cfg.o.optString("search_position", "top"), listOf("top" to "Arriba", "bottom" to "Abajo"), "search_position")
            color("search_bg", "Fondo del buscador")
            toggle("show_tabs", "Mostrar pestañas de cajones")
            choice("Estilo de pestañas", cfg.tabStyle, listOf("pill" to "Píldora", "underline" to "Subrayado", "text" to "Solo texto"), "tab_style")
            color("tab_active_color", "Pestaña activa")
            color("tab_inactive_color", "Pestañas inactivas")
            color("accent", "Color de acento")
        } else {
            // ---------------- Apariencia ----------------
            section("Apariencia (cristal espacial)")
            shapePreview()
            note("Todos los íconos usan el squircle continuo. Para el desenfoque real del cristal, en el escritorio mantén presionado › Personalizar › Fondo para el cristal.", small = true)
            choice("Íconos", cfg.iconTheme, listOf(
                "light" to "Claro", "dark" to "Oscuro (fondo carbón)", "glass" to "Cristal transparente", "tinted" to "Tintado dinámico"), "icon_theme")
            if (cfg.iconTheme == "tinted") color("icon_tint", "Color del tintado")
            floatSlider("glass_intensity", "Intensidad del cristal", 0.4f, 1.6f, 0.05f, percentOf = 1f, live = true)
            intSlider("icon_size_pct", "Tamaño de íconos (%)", 80, 130)
            floatSlider("icon_inner_scale", "Zoom del dibujo dentro del ícono", 0.8f, 1.2f, 0.01f, percentOf = 1f, live = true)
            color("icon_bg_color", "Fondo para íconos antiguos (modo claro)")

            // ---------------- Biblioteca ----------------
            section("Biblioteca de apps")
            note("Es la última página a la derecha. Agrupa tus apps por categoría; tus categorías propias y grupos también aparecen ahí. Toca el buscador o tira hacia abajo para la lista alfabética.", small = true)
            color("accent", "Color de acento")
        }

        // ---------------- Texto y fuentes ----------------
        section("Texto y fuentes")
        fontRow("label", "Fuente de los nombres de apps")
        toggle("label_bold", "Negrita", live = true)
        toggle("label_italic", "Cursiva", live = true)
        floatSlider("label_spacing", "Espaciado entre letras", -0.05f, 0.3f, 0.01f, live = true)
        floatSlider("label_size_sp", "Tamaño de texto", 8f, 18f, 0.5f, live = true)
        toggle("show_labels_home", "Nombres en el escritorio")
        color("label_color", "Color de nombres (escritorio)")
        toggle("label_shadow", "Sombra en el texto", live = true)
        fontRow("ui", "Fuente del cajón, pestañas y menús")
        toggle("ui_bold", "Negrita en cajón y menús")

        // ---------------- Carpetas y grupos ----------------
        section("Carpetas")
        intSlider("folder_columns", "Columnas dentro de carpetas", 3, 5)

        // ---------------- Escritorio ----------------
        section("Escritorio")
        toggle("pet_enabled", "Natsuki paseando detrás de las apps")
        intSlider("grid_cols", "Columnas", 2, 8)
        intSlider("grid_rows", "Filas", 3, 10)
        intSlider("dock_slots", "Íconos en el dock", 0, if (cfg.uiStyle == "classic") 7 else 4)
        toggle("show_dock", "Mostrar dock")
        choice("Indicador de páginas", cfg.pageIndicator, listOf("dots" to "Micro-píldora con puntos", "none" to "Ninguno"), "page_indicator")
        toggle("show_badges", "Puntos de notificación")
        if (cfg.uiStyle == "classic") color("badge_color", "Color de los puntos")
        floatSlider("wallpaper_dim", "Oscurecer fondo", 0f, 0.8f, 0.05f, percentOf = 1f)
        toggle("status_bar_visible", "Mostrar barra de estado")

        // ---------------- Animaciones ----------------
        section("Animaciones")
        choice("Al abrir una app", cfg.appOpenAnim, listOf(
            "zoom" to "Crecer desde el ícono", "reveal" to "Revelar desde el ícono", "slide_up" to "Subir", "fade" to "Desvanecer",
            "pop" to "Rebote", "system" to "La del sistema (One UI)", "none" to "Sin animación"), "app_open_anim")
        choice("Transición entre páginas", cfg.transition, listOf(
            "slide" to "Deslizar", "cube" to "Cubo", "depth" to "Profundidad", "fade" to "Desvanecer", "stack" to "Pila", "rotate" to "Rueda", "flip" to "Voltear"), "transition")
        toggle("infinite_scroll", "Scroll infinito entre páginas")
        note("Todo se mueve con resortes. Estándar: rigidez 400 y amortiguación 0.75 (LowBouncy / MediumLow).", small = true)
        intSlider("spring_stiffness", "Rigidez del resorte de páginas", 100, 1500, step = 20)
        floatSlider("spring_damping", "Amortiguación (bajo = rebota más)", 0.4f, 1.5f, 0.01f)
        toggle("haptics", "Vibración al mantener presionado")
        toggle("page_haptics", "Vibración suave al cambiar de página")

        // ---------------- Gestos ----------------
        section("Gestos")
        val actions = listOf("none" to "Nada", "notifications" to "Notificaciones", "drawer" to "Biblioteca de apps", "search" to "Spotlight",
            "google_home" to "Google Home", "lock_screen" to "Bloquear pantalla", "settings" to "Ajustes")
        choice("Deslizar hacia arriba", cfg.swipeUp, actions, "swipe_up")
        choice("Deslizar hacia abajo", cfg.swipeDown, actions, "swipe_down")
        choice("Doble toque", cfg.doubleTap, actions, "double_tap")
        note("Con «Spotlight» en deslizar hacia abajo, el fondo se desenfoca siguiendo tu dedo.", small = true)

        // ---------------- Seguridad ----------------
        section("Seguridad")
        // Método de desbloqueo de las apps bloqueadas (además de la huella).
        choice("Desbloqueo", if (Core.hasPassword()) AppLock.kindName() else "Sin configurar", AppLock.KINDS.map { it.second }) { i, _ ->
            AppLock.change(this, AppLock.KINDS[i].first) { rebuild() }
        }
        if (Core.hasPassword()) button("Cambiar ${AppLock.kindName().let { if (it == "PIN") it else it.lowercase() }}") { AppLock.change(this, AppLock.kind()) { rebuild() } }
        toggle("prefer_biometric", "Usar huella primero")
        intSlider("lock_grace_seconds", "Sigue abierta tras salir (s)", 5, 300, step = 5)
        button("Bloqueo reforzado: " + if (MiauAccessibility.instance != null) "activo ✓" else "desactivado (tocar para activar)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        // ---------------- Integraciones ----------------
        section("Integraciones")
        button("Acceso a notificaciones: " + if (NotifStore.hasAccess(this)) "concedido ✓" else "tocar para conceder") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        button("Google Home: " + HomeBridges.bridge.status) { HomeBridges.bridge.connect(force = true) }
        button("Gestor de APKs") { startActivity(Intent(this, ApkManagerActivity::class.java)) }
        button("Elegir launcher predeterminado") { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        toggle("auto_add_new_apps_to_home", "Poner apps nuevas en el escritorio")
        button("Restablecer apariencia (conserva tu escritorio)") { resetLook() }

        // ---------------- Respaldo ----------------
        section("Respaldo")
        button("Exportar toda mi configuración") {
            saveBackup.launch("MiauLauncher_" + java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.US).format(java.util.Date()) + ".zip")
        }
        button("Importar configuración…") { openBackup.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
        note("Incluye escritorio, dock, carpetas, ajustes, íconos y fuentes propias. No incluye tu contraseña, PIN o patrón. Los widgets se vuelven a colocar a mano en otro teléfono.", small = true)

        // ---------------- Actualizaciones ----------------
        section("Actualizaciones")
        val upd = Updater.load(this)
        button("Buscar actualizaciones (tienes la ${BuildConfig.VERSION_NAME})") { Updater.check(this) }
        button("Repositorio: ${upd.repo}") {
            prompt("Repositorio de GitHub", initial = upd.repo, hint = "usuario/repo") { r ->
                if (!Updater.validRepo(r)) return@prompt toast("Escríbelo como usuario/repo")
                Updater.save(this, upd.copy(repo = r)); rebuild()
            }
        }
        button("Token de GitHub: " + if (upd.token.isEmpty()) "sin token" else "guardado ✓") {
            prompt("Token de GitHub", hint = "Vacío = borrar el guardado", password = true) { t -> Updater.save(this, upd.copy(token = t)); rebuild() }
        }
        note("Al volver al escritorio busca una versión nueva cada 12 horas y te avisa. El token solo hace falta si el repositorio es privado; se queda en este teléfono y no se incluye en el respaldo.", small = true)

        note("MiauLauncher ${BuildConfig.VERSION_NAME} · cristal espacial · núcleo en Rust · hecho para el Galaxy A06 5G")
    }

    // ---------------- Vista previa de forma ----------------

    private fun shapePreview() {
        val apps = MiauApp.instance.repo.allApps().take(4)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF3A4A7A.toInt(), 0xFF7A4A6A.toInt())).apply { cornerRadius = 22f.dp }
            setPadding(8.dp, 14.dp, 8.dp, 10.dp)
        }
        apps.forEach { a ->
            row.addView(AppIconView(this).apply {
                icon = MiauApp.instance.repo.icon(a); label = a.label; iconKey = dev.obed.miaulauncher.ui.IconRenderer.keyOf(a)
                setLabelStyle(cfg.labelSizeSp.sp, Color.WHITE, cfg.labelShadow)
                previews += this
            }, LinearLayout.LayoutParams(0, 96.dp, 1f))
        }
        row.addView(AppIconView(this).apply {
            label = "Carpeta"
            folderIcons = apps.map { dev.obed.miaulauncher.ui.IconRenderer.keyOf(it) to MiauApp.instance.repo.icon(it) }
            setLabelStyle(cfg.labelSizeSp.sp, Color.WHITE, cfg.labelShadow)
            previews += this
        }, LinearLayout.LayoutParams(0, 96.dp, 1f))
        col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dp })
    }

    private fun currentPresetName(): String {
        if (cfg.iconShape == "system") return "Del sistema"
        val r = cfg.shapeRadii; val e = cfg.shapeExponent
        return Style.PRESETS.firstOrNull { (_, pr, pe) -> pr.indices.all { kotlin.math.abs(pr[it] - r[it]) < 0.005f } && kotlin.math.abs(pe - e) < 0.01f }?.first ?: "Personalizada"
    }

    private fun curvName(e: Float) = when {
        e < 0.85f -> "Cóncava"
        e < 1.3f -> "Bisel"
        e < 2.6f -> "Redonda"
        e < 5f -> "Suave (squircle)"
        else -> "Casi recta"
    } + "  (%.2f)".format(e)

    // ---------------- Fuentes ----------------

    private fun fontRow(target: String, label: String) {
        val fam = if (target == "label") cfg.labelFont else cfg.uiFont
        val path = if (target == "label") cfg.labelFontPath else cfg.uiFontPath
        val (row, value) = rowText(label, Fonts.name(fam, path))
        value.typeface = Fonts.load(fam, path, false, false)
        row.setOnClickListener {
            val names = Fonts.SYSTEM.map { it.second } + "Importar archivo .ttf / .otf…"
            choose(label, names) { i ->
                if (i < Fonts.SYSTEM.size) {
                    cfg.o.put("${target}_font", Fonts.SYSTEM[i].first); changed(rebuild = true)
                } else { fontTarget = target; pickFont.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")) }
            }
        }
        col.addView(row)
    }

    private fun importFont(uri: Uri) {
        val name = displayName(uri) ?: "fuente.ttf"
        val dir = File(filesDir, "fonts").apply { mkdirs() }
        val f = File(dir, name.replace('/', '_'))
        // Se copia aparte y se renombra: sobrescribir una fuente en uso (está mapeada en memoria) puede cerrar la app.
        val tmp = File(dir, ".nueva")
        val ok = runCatching {
            contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            Typeface.createFromFile(tmp)
            check(tmp.renameTo(f))
        }.isSuccess
        Fonts.forget(f.absolutePath)
        if (!ok) { tmp.delete(); toast("Ese archivo no es una fuente válida"); return }
        cfg.o.put("${fontTarget}_font", "custom")
        cfg.o.put("${fontTarget}_font_path", f.absolutePath)
        changed(rebuild = true)
        toast("Fuente «${f.nameWithoutExtension}» aplicada")
    }

    private fun resetLook() {
        val keep = setOf("grid_cols", "grid_rows", "dock_slots", "swipe_up", "swipe_down", "double_tap", "lock_grace_seconds", "prefer_biometric", "auto_add_new_apps_to_home", "lock_type")
        val fresh = JSONObject()
        dev.obed.miaulauncher.LookPreset.apply(fresh)
        keep.forEach { k -> if (cfg.o.has(k)) fresh.put(k, cfg.o.get(k)) }
        Core.setConfig(fresh.toString())
        MiauApp.instance.configVersion++
        rebuild()
    }

    // ---------------- Constructores de filas ----------------

    private fun title(t: String) = col.addView(TextView(this).apply { text = t; textSize = 28f; paint.isFakeBoldText = true; setPadding(0, 0, 0, 8.dp) })
    private fun section(t: String) = col.addView(TextView(this).apply {
        text = t.uppercase(); textSize = 12.5f; setTextColor(cfg.accent); paint.isFakeBoldText = true; setPadding(0, 26.dp, 0, 6.dp)
    })
    private fun sub(t: String) = col.addView(TextView(this).apply { text = t; textSize = 14f; alpha = 0.8f; paint.isFakeBoldText = true; setPadding(0, 14.dp, 0, 0) })
    private fun note(t: String, small: Boolean = false) = col.addView(TextView(this).apply {
        text = t; alpha = 0.6f; textSize = if (small) 13f else 14f
        setPadding(0, if (small) 2.dp else 28.dp, 0, 0); gravity = if (small) Gravity.START else Gravity.CENTER
    })

    private fun rowText(label: String, value: String): Pair<View, TextView> {
        val v = TextView(this).apply { text = value; alpha = 0.75f; maxWidth = 200.dp; gravity = Gravity.END }
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, 12.dp, 0, 4.dp); gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = label; textSize = 16f }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(v)
        }
        return r to v
    }

    private fun toggle(key: String, label: String, live: Boolean = false) {
        col.addView(Switch(this).apply {
            text = label; textSize = 16f; isChecked = cfg.o.optBoolean(key)
            setPadding(0, 10.dp, 0, 10.dp)
            setOnCheckedChangeListener { _, c -> cfg.o.put(key, c); changed() }
        })
    }

    private fun intSlider(key: String, label: String, min: Int, max: Int, step: Int = 1) {
        val cur = cfg.o.optDouble(key, min.toDouble()).roundToInt()
        val (row, value) = rowText(label, "$cur")
        col.addView(row)
        col.addView(SeekBar(this).apply {
            this.max = (max - min) / step; progress = (cur - min) / step
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { value.text = "${min + p * step}" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar) { cfg.o.put(key, min + s.progress * step); changed() }
            })
        })
    }

    /** Slider decimal. `percentOf` muestra el valor como % de ese máximo. `live` guarda mientras se mueve. */
    private fun floatSlider(
        key: String, label: String, min: Float, max: Float, step: Float, percentOf: Float? = null,
        get: (() -> Float)? = null, set: ((Float) -> Unit)? = null, live: Boolean = false, rebuildAfter: Boolean = false,
    ) {
        val cur = get?.invoke() ?: cfg.o.optDouble(key, min.toDouble()).toFloat()
        fun fmt(v: Float) = if (percentOf != null) "${(v / percentOf * 100).roundToInt()} %" else if (step >= 1f) "${v.roundToInt()}" else "%.2f".format(v)
        val (row, value) = rowText(label, fmt(cur))
        col.addView(row)
        fun store(v: Float) { if (set != null) set(v) else cfg.o.put(key, v.toDouble()) }
        col.addView(SeekBar(this).apply {
            this.max = ((max - min) / step).roundToInt(); progress = ((cur - min) / step).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    val v = min + p * step
                    value.text = fmt(v)
                    if (u && live) { store(v); preview() }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar) {
                    store(min + s.progress * step)
                    changed(rebuild = rebuildAfter)
                }
            })
        })
    }

    private fun choice(label: String, currentLabel: String, options: List<String>, onPick: (Int, String) -> Unit) {
        val (row, value) = rowText(label, currentLabel)
        row.setOnClickListener { choose(label, options) { i -> value.text = options[i]; onPick(i, options[i]) } }
        col.addView(row)
    }

    private fun choice(label: String, current: String, options: List<Pair<String, String>>, key: String) {
        val (row, value) = rowText(label, options.firstOrNull { it.first == current }?.second ?: current)
        row.setOnClickListener {
            choose(label, options.map { it.second }) { i -> cfg.o.put(key, options[i].first); value.text = options[i].second; changed() }
        }
        col.addView(row)
    }

    private fun color(key: String, label: String) {
        val cur = cfg.o.optLong(key, 0xFFFFFFFF).toInt()
        val swatch = View(this).apply { background = rounded(cur, 12f).apply { setStroke(1.dp, 0x55FFFFFF) } }
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, 12.dp, 0, 8.dp); gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = label; textSize = 16f }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(swatch, LinearLayout.LayoutParams(44.dp, 28.dp))
            setOnClickListener {
                ColorPicker.show(this@SettingsActivity, label, cfg.o.optLong(key, 0xFFFFFFFF).toInt()) { c ->
                    cfg.o.put(key, c.toLong() and 0xFFFFFFFFL)
                    swatch.background = rounded(c, 12f).apply { setStroke(1.dp, 0x55FFFFFF) }
                    changed()
                }
            }
        }
        col.addView(r)
    }

    private fun button(label: String, onClick: () -> Unit) {
        col.addView(TextView(this).apply {
            text = label; textSize = 16f; setPadding(0, 14.dp, 0, 14.dp); setTextColor(cfg.accent)
            setOnClickListener { onClick() }
        })
    }

    @Suppress("unused")
    private fun hscroll(v: View) = HorizontalScrollView(this).apply { addView(v) }
}
