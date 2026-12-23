package dev.obed.miaulauncher.apk

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.app.Dialog
import android.content.pm.PackageInstaller
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.view.Window
import android.widget.FrameLayout
import android.widget.ScrollView
import dev.obed.miaulauncher.rounded
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.obed.miaulauncher.Core
import dev.obed.miaulauncher.dialog
import dev.obed.miaulauncher.displayName
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.toast
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Instalador (APK, APKS, XAPK) y gestor de apps instaladas: abrir, info, extraer, desinstalar.
 * Diseño de lista agrupada como en iOS, con hojas que suben desde abajo; la instalación muestra
 * su progreso y un registro que se puede exportar si algo falla.
 */
@SuppressLint("NotifyDataSetChanged", "SetTextI18n")
class ApkManagerActivity : ComponentActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val all = ArrayList<Row>()
    private val shown = ArrayList<Row>()
    private val adapter = Adapter()
    private lateinit var progress: ProgressBar
    private lateinit var countText: TextView
    private var extractTarget: Row? = null
    private var logToExport = ""
    private var query = ""
    /** Progreso del sistema durante una instalación; hay que quitarlo o retiene esta pantalla. */
    private var sessionCb: PackageInstaller.SessionCallback? = null

    data class Row(val pkg: String, val label: String, val version: String, val size: Long, val installed: Long, val icon: Drawable, val ai: ApplicationInfo)

    // Paleta iOS (claro / oscuro según el sistema).
    private val dark by lazy { resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
    private val cBg get() = if (dark) 0xFF000000.toInt() else 0xFFF2F2F7.toInt()
    private val cCard get() = if (dark) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()
    private val cFill get() = if (dark) 0x3D767680 else 0x1F767680
    private val cText get() = if (dark) Color.WHITE else Color.BLACK
    private val cText2 get() = 0xFF8E8E93.toInt()
    private val cSep get() = if (dark) 0xFF38383A.toInt() else 0xFFC6C6C8.toInt()
    private val cBlue get() = if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()
    private val cRed get() = if (dark) 0xFFFF453A.toInt() else 0xFFFF3B30.toInt()
    private val cGreen get() = if (dark) 0xFF30D158.toInt() else 0xFF34C759.toInt()
    private val cOrange get() = if (dark) 0xFFFF9F0A.toInt() else 0xFFFF9500.toInt()

    private val pickApk = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::inspect) }
    private val saveApk = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val r = extractTarget ?: return@registerForActivityResult
        if (uri != null) extract(r, uri)
    }
    private val saveLog = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@registerForActivityResult
        val ok = runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(logToExport.toByteArray()) } }.isSuccess
        toast(if (ok) "Registro guardado" else "No se pudo guardar el registro")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = cBg; window.navigationBarColor = cBg
        if (!dark) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val filter = EditText(this).apply {
            hint = "Buscar"; setSingleLine(); textSize = 17f; setTextColor(cText); setHintTextColor(cText2)
            background = rounded(cFill, 10f); setPadding(12.dp, 0, 12.dp, 0)
            setCompoundDrawablesRelativeWithIntrinsicBounds(dev.obed.miaulauncher.ui.Glyph(dev.obed.miaulauncher.ui.Glyph.Kind.SEARCH, cText2, 0.1f).apply { setBounds(0, 0, 18.dp, 18.dp) }, null, null, null)
            compoundDrawablePadding = 6.dp
        }
        val installBtn = filledButton("Instalar APK, APKS o XAPK") {
            pickApk.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "application/octet-stream", "*/*"))
        }
        progress = ProgressBar(this).apply { isIndeterminate = true; visibility = View.GONE; indeterminateTintList = ColorStateList.valueOf(cText2) }
        countText = TextView(this).apply { textSize = 13f; setTextColor(cText2); setPadding(16.dp, 22.dp, 16.dp, 6.dp) }
        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context); adapter = this@ApkManagerActivity.adapter
            background = rounded(cCard, 12f); clipToOutline = true
            addItemDecoration(Separators())
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(cBg)
            setPadding(16.dp, 8.dp, 16.dp, 0)
            addView(TextView(context).apply {
                text = "Apps"; textSize = 34f; setTextColor(cText); typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setPadding(4.dp, 18.dp, 0, 10.dp)
            })
            addView(filter, LinearLayout.LayoutParams(-1, 38.dp))
            addView(installBtn, LinearLayout.LayoutParams(-1, 50.dp).apply { topMargin = 14.dp })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(countText, LinearLayout.LayoutParams(0, -2, 1f))
                addView(progress, LinearLayout.LayoutParams(18.dp, 18.dp).apply { topMargin = 14.dp; marginEnd = 12.dp })
            })
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = 12.dp })
        }
        setContentView(col)
        filter.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = applyFilter(s?.toString().orEmpty())
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW }?.let(::inspect)
    }

    override fun onDestroy() {
        Installer.onStatus = null
        dropSessionCallback()
        // Al terminar lo pendiente, borra la copia del paquete (pueden ser cientos de MB).
        io.execute { File(cacheDir, "install").deleteRecursively() }
        io.shutdown()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        loadApps()
    }

    private fun dropSessionCallback() {
        sessionCb?.let { packageManager.packageInstaller.unregisterSessionCallback(it) }
        sessionCb = null
    }

    private fun loadApps() {
        if (isDestroyed) return
        progress.visibility = View.VISIBLE
        io.execute {
            val pm = packageManager
            val rows = pm.getInstalledApplications(0)
                .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 }
                .mapNotNull { ai ->
                    runCatching {
                        val pi = pm.getPackageInfo(ai.packageName, 0)
                        val size = (listOf(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())).sumOf { File(it).length() }
                        Row(ai.packageName, pm.getApplicationLabel(ai).toString(), pi.versionName ?: "", size, pi.firstInstallTime, pm.getApplicationIcon(ai), ai)
                    }.getOrNull()
                }.sortedBy { it.label.lowercase() }
            runOnUiThread {
                all.clear(); all.addAll(rows)
                applyFilter(query)
                progress.visibility = View.GONE
            }
        }
    }

    private fun applyFilter(q: String) {
        query = q
        shown.clear()
        shown.addAll(if (q.isBlank()) all else all.filter { it.label.contains(q, true) || it.pkg.contains(q, true) })
        countText.text = "${shown.size} APPS INSTALADAS"
        adapter.notifyDataSetChanged()
    }

    // ---------------- Piezas de interfaz ----------------

    private fun filledButton(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 17f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(cBlue, 14f), null)
        setOnClickListener { onClick() }
    }

    private fun plainButton(t: String, color: Int = cBlue, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 17f; gravity = Gravity.CENTER; setTextColor(color)
        background = RippleDrawable(ColorStateList.valueOf(cFill), rounded(cFill, 14f), null)
        setOnClickListener { onClick() }
    }

    /** Ícono con forma de squircle aproximada (radio del 22.5 %). */
    private fun iconView(d: Drawable?, size: Int) = ImageView(this).apply {
        setImageDrawable(d); scaleType = ImageView.ScaleType.FIT_CENTER
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, v.width * 0.225f)
        }
        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(size, size)
    }

    /** Hoja que sube desde abajo con tarjeta redondeada (como las de iOS). */
    private fun sheet(content: View, cancelable: Boolean = true): Dialog = Dialog(this).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(FrameLayout(this@ApkManagerActivity).apply {
            setPadding(8.dp, 0, 8.dp, 8.dp)
            addView(content.apply { background = rounded(cCard, 22f); clipToOutline = true })
        })
        setCancelable(cancelable)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setWindowAnimations(android.R.style.Animation_InputMethod)
            setDimAmount(0.4f)
        }
    }

    private fun infoRow(parent: LinearLayout, k: String, v: String, last: Boolean = false) {
        parent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(16.dp, 11.dp, 16.dp, 11.dp)
            addView(TextView(context).apply { text = k; textSize = 15f; setTextColor(cText) }, LinearLayout.LayoutParams(-2, -2))
            addView(TextView(context).apply { text = v; textSize = 15f; setTextColor(cText2); gravity = Gravity.END; maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 16.dp })
        })
        if (!last) parent.addView(View(this).apply { setBackgroundColor(cSep) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = 16.dp })
    }

    private fun group() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(cFill, 12f) }

    private fun header(icon: Drawable?, title: String, sub: String?, subColor: Int = cText2) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        addView(View(context).apply { background = rounded(cText2, 3f) }, LinearLayout.LayoutParams(36.dp, 5.dp).apply { bottomMargin = 16.dp })
        if (icon != null) addView(iconView(icon, 64.dp))
        addView(TextView(context).apply {
            text = title; textSize = 20f; setTextColor(cText); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD); setPadding(0, 10.dp, 0, 2.dp)
        })
        if (sub != null) addView(TextView(context).apply { text = sub; textSize = 14f; setTextColor(subColor); gravity = Gravity.CENTER })
    }

    // ---------------- Instalación ----------------

    private fun inspect(uri: Uri) {
        progress.visibility = View.VISIBLE
        io.execute {
            val name = displayName(uri) ?: "paquete.apk"
            val dir = File(cacheDir, "install").apply { deleteRecursively(); mkdirs() }
            val file = File(dir, name.replace('/', '_'))
            val copied = runCatching { contentResolver.openInputStream(uri)!!.use { i -> file.outputStream().use { i.copyTo(it, 1 shl 16) } } }.isSuccess
            val res = if (copied) JSONObject(Core.inspectApk(file.absolutePath)) else JSONObject().put("ok", false).put("error", "No se pudo leer el archivo")
            // Etiqueta e ícono reales (Android sabe leer resources.arsc).
            var label: String? = null
            var icon: Drawable? = null
            if (res.optBoolean("ok")) {
                val info = res.getJSONObject("info")
                val base = if (info.optString("kind") == "bundle") extractBase(file, info) else file
                base?.let { b ->
                    packageManager.getPackageArchiveInfo(b.absolutePath, 0)?.applicationInfo?.let { ai ->
                        ai.sourceDir = b.absolutePath; ai.publicSourceDir = b.absolutePath
                        label = packageManager.getApplicationLabel(ai).toString()
                        icon = packageManager.getApplicationIcon(ai)
                    }
                }
            }
            runOnUiThread { progress.visibility = View.GONE; confirm(file, res, label, icon) }
        }
    }

    private fun extractBase(bundle: File, info: JSONObject): File? = runCatching {
        val splits = info.getJSONArray("splits")
        val baseName = (0 until splits.length()).map { splits.getString(it) }
            .firstOrNull { it.endsWith("base.apk") || it.endsWith("base-master.apk") } ?: splits.getString(0)
        ZipFile(bundle).use { z ->
            val out = File(bundle.parentFile, "base_preview.apk")
            z.getInputStream(z.getEntry(baseName)).use { i -> out.outputStream().use { i.copyTo(it) } }
            out
        }
    }.getOrNull()

    private fun confirm(file: File, res: JSONObject, label: String?, icon: Drawable?) {
        if (!res.optBoolean("ok")) { dialog().setTitle("Archivo no válido").setMessage(res.optString("error")).setPositiveButton("OK", null).show(); return }
        val info = res.getJSONObject("info")
        val pkg = info.getString("package")
        val newCode = info.optLong("version_code")
        val installed = runCatching { packageManager.getPackageInfo(pkg, 0) }.getOrNull()
        val oldCode = installed?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else 0L }
        val (status, statusColor) = when {
            installed == null -> "Nueva instalación" to cGreen
            newCode > (oldCode ?: 0) -> "Actualización: ${installed.versionName} → ${info.optString("version_name")}" to cBlue
            newCode == oldCode -> "Reinstalar la misma versión (${installed.versionName})" to cText2
            else -> "Es más antigua que la instalada (${installed.versionName}). Android no deja bajar de versión sin desinstalar." to cOrange
        }
        val minSdk = info.optInt("min_sdk")
        val perms = info.optJSONArray("permissions")
        val permText = (0 until (perms?.length() ?: 0)).map { perms!!.getString(it).substringAfterLast('.') }
        val name = label ?: info.optString("label", pkg)

        lateinit var dlg: Dialog
        val details = group().apply {
            infoRow(this, "Versión", "${info.optString("version_name")} ($newCode)")
            infoRow(this, "Tamaño", Formatter.formatShortFileSize(this@ApkManagerActivity, info.optLong("size_bytes")))
            infoRow(this, "Android", "mínimo API $minSdk · objetivo API ${info.optInt("target_sdk")}")
            if (info.optString("kind") == "bundle") infoRow(this, "Paquete dividido", "${info.optJSONArray("splits")?.length()} APKs")
            infoRow(this, "Paquete", pkg, last = true)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(16.dp, 10.dp, 16.dp, 16.dp)
            addView(header(icon, name, status, statusColor))
            if (minSdk > Build.VERSION.SDK_INT) addView(TextView(context).apply {
                text = "Requiere un Android más nuevo que el de este teléfono (API ${Build.VERSION.SDK_INT})."
                textSize = 14f; setTextColor(cRed); gravity = Gravity.CENTER; setPadding(0, 6.dp, 0, 0)
            })
            addView(details, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18.dp })
            if (permText.isNotEmpty()) addView(TextView(context).apply {
                text = "PERMISOS (${permText.size})\n" + permText.take(30).joinToString(" · ")
                textSize = 12.5f; setTextColor(cText2); setPadding(4.dp, 14.dp, 4.dp, 0); maxLines = 6
            })
            addView(filledButton("Instalar") { dlg.dismiss(); doInstall(file, info, name, icon) }, LinearLayout.LayoutParams(-1, 50.dp).apply { topMargin = 18.dp })
            addView(plainButton("Cancelar") { dlg.dismiss() }, LinearLayout.LayoutParams(-1, 50.dp).apply { topMargin = 8.dp })
        }
        dlg = sheet(body).also { it.show() }
    }

    private fun doInstall(file: File, info: JSONObject, name: String, icon: Drawable?) {
        if (!packageManager.canRequestPackageInstalls()) {
            toast("Permite que MiauLauncher instale apps y vuelve a intentarlo")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val pkg = info.optString("package")
        val log = StringBuilder()
        val stamp = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)

        // Hoja de progreso
        val statusText = TextView(this).apply { text = "Preparando…"; textSize = 14f; setTextColor(cText2); gravity = Gravity.CENTER }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = ColorStateList.valueOf(cBlue); progressBackgroundTintList = ColorStateList.valueOf(cFill)
            indeterminateTintList = ColorStateList.valueOf(cBlue)
        }
        val logView = TextView(this).apply {
            textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(cText2); setTextIsSelectable(true); setPadding(12.dp, 10.dp, 12.dp, 10.dp)
        }
        val logBox = ScrollView(this).apply { addView(logView); background = rounded(cFill, 12f); visibility = View.GONE }
        val toggle = plainButton("Ver registro") {}.apply { textSize = 15f }
        toggle.setOnClickListener {
            val show = logBox.visibility != View.VISIBLE
            logBox.visibility = if (show) View.VISIBLE else View.GONE
            toggle.text = if (show) "Ocultar registro" else "Ver registro"
        }
        val export = plainButton("Exportar registro") {
            logToExport = synchronized(log) { log.toString() }
            saveLog.launch("instalacion_${pkg}_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(Date())}.txt")
        }.apply { textSize = 15f }
        lateinit var dlg: Dialog
        val close = filledButton("Cerrar") { dlg.dismiss() }.apply { isEnabled = false; alpha = 0.4f }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(16.dp, 10.dp, 16.dp, 16.dp)
            addView(header(icon, name, null))
            addView(statusText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4.dp })
            addView(bar, LinearLayout.LayoutParams(-1, 8.dp).apply { topMargin = 14.dp })
            addView(logBox, LinearLayout.LayoutParams(-1, 220.dp).apply { topMargin = 14.dp })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(toggle, LinearLayout.LayoutParams(0, 44.dp, 1f).apply { marginEnd = 4.dp })
                addView(export, LinearLayout.LayoutParams(0, 44.dp, 1f).apply { marginStart = 4.dp })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14.dp })
            addView(close, LinearLayout.LayoutParams(-1, 50.dp).apply { topMargin = 8.dp })
        }
        dlg = sheet(body, cancelable = false).also { it.show() }

        // Se escribe desde el hilo de copia y desde el principal.
        fun add(line: String) {
            val text = synchronized(log) { log.append(stamp.format(Date())).append("  ").append(line).append('\n').toString() }
            runOnUiThread { logView.text = text; logBox.post { logBox.fullScroll(View.FOCUS_DOWN) } }
        }
        fun done(ok: Boolean, text: String) {
            bar.isIndeterminate = false; bar.progress = if (ok) 1000 else bar.progress
            bar.progressTintList = ColorStateList.valueOf(if (ok) cGreen else cRed)
            statusText.text = text; statusText.setTextColor(if (ok) cGreen else cRed)
            dlg.setCancelable(true)
            close.isEnabled = true; close.alpha = 1f
            if (ok) packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                close.text = "Abrir"; close.setOnClickListener { dlg.dismiss(); startActivity(launch) }
            }
            if (!ok) { logBox.visibility = View.VISIBLE; toggle.text = "Ocultar registro" }
            loadApps()
        }

        // Datos que ayudan a diagnosticar
        add("MiauLauncher ${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()}")
        add("Teléfono: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.joinToString()}")
        add("Archivo: ${file.name} (${file.length() / 1024} KB)")
        add("Paquete: $pkg · versión ${info.optString("version_name")} (${info.optLong("version_code")}) · minSdk ${info.optInt("min_sdk")} · targetSdk ${info.optInt("target_sdk")}")
        runCatching { packageManager.getPackageInfo(pkg, 0) }.getOrNull()?.let {
            add("Instalada ahora: ${it.versionName} (${if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else 0})")
        } ?: add("No está instalada")
        info.optJSONArray("splits")?.let { sp -> add("Splits: " + (0 until sp.length()).joinToString { sp.getString(it) }) }
        add("Espacio libre: ${Formatter.formatShortFileSize(this, filesDir.usableSpace)}")

        // Progreso que reporta el sistema tras confirmar la sesión.
        var session = -1
        val cb = object : PackageInstaller.SessionCallback() {
            override fun onCreated(id: Int) {}
            override fun onBadgingChanged(id: Int) {}
            override fun onActiveChanged(id: Int, active: Boolean) {}
            override fun onProgressChanged(id: Int, p: Float) { if (id == session) add("Android: ${(p * 100).toInt()} %") }
            override fun onFinished(id: Int, success: Boolean) { if (id == session) add("Sesión terminada: ${if (success) "éxito" else "falló"}") }
        }
        sessionCb = cb
        packageManager.packageInstaller.registerSessionCallback(cb, Handler(Looper.getMainLooper()))
        Installer.onStatus = { st, msg, extras ->
            add("Estado: ${Installer.explain(st)}" + if (msg.isNotBlank()) " — $msg" else "")
            if (extras.isNotBlank()) add("Detalles:\n$extras")
            when (st) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> statusText.text = "Confirma la instalación en el aviso de Android"
                else -> {
                    dropSessionCallback()
                    Installer.onStatus = null
                    done(st == PackageInstaller.STATUS_SUCCESS, if (st == PackageInstaller.STATUS_SUCCESS) "Instalada ✓" else Installer.explain(st))
                }
            }
        }

        var lastPct = -1
        io.execute {
            val err = runCatching {
                session = Installer.install(this, file, info, ::add) { f ->
                    val pct = (f * 100).toInt()
                    if (pct != lastPct) { lastPct = pct; runOnUiThread { bar.progress = (f * 900).toInt(); statusText.text = "Copiando… $pct %" } }
                }
            }.exceptionOrNull()
            runOnUiThread {
                if (err != null) {
                    add("ERROR: ${err.javaClass.simpleName}: ${err.message}")
                    err.stackTrace.take(8).forEach { add("    at $it") }
                    dropSessionCallback()
                    Installer.onStatus = null
                    done(false, "Error al instalar: ${err.message}")
                } else if (close.isEnabled.not()) {
                    statusText.text = "Instalando…"; bar.isIndeterminate = true
                }
            }
        }
    }

    // ---------------- Gestión ----------------

    /** Hoja de acciones al estilo iOS: tarjeta con la app y sus acciones, y «Cancelar» aparte. */
    private fun manage(r: Row) {
        lateinit var dlg: Dialog
        val actions = group()
        fun action(t: String, color: Int = cBlue, last: Boolean = false, f: () -> Unit) {
            actions.addView(TextView(this).apply {
                text = t; textSize = 17f; setTextColor(color); gravity = Gravity.CENTER; setPadding(0, 14.dp, 0, 14.dp)
                background = RippleDrawable(ColorStateList.valueOf(cFill), null, ColorDrawable(Color.WHITE))
                setOnClickListener { dlg.dismiss(); f() }
            })
            if (!last) actions.addView(View(this).apply { setBackgroundColor(cSep) }, LinearLayout.LayoutParams(-1, 1))
        }
        action("Abrir") { packageManager.getLaunchIntentForPackage(r.pkg)?.let { startActivity(it) } ?: toast("Esta app no tiene pantalla de inicio") }
        action("Información de la app") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${r.pkg}"))) }
        action("Extraer APK") {
            extractTarget = r
            val ext = if (r.ai.splitSourceDirs.isNullOrEmpty()) "apk" else "apks"
            saveApk.launch("${r.label.replace(' ', '_')}_${r.version}.$ext")
        }
        action("Desinstalar", cRed, last = true) { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${r.pkg}"))) }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(16.dp, 10.dp, 16.dp, 16.dp)
            addView(header(r.icon, r.label, "${r.version} · ${Formatter.formatShortFileSize(this@ApkManagerActivity, r.size)}"))
            addView(TextView(context).apply { text = r.pkg; textSize = 12f; setTextColor(cText2); gravity = Gravity.CENTER; setPadding(0, 2.dp, 0, 0) })
            addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 18.dp })
            addView(plainButton("Cancelar") { dlg.dismiss() }.apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) },
                LinearLayout.LayoutParams(-1, 50.dp).apply { topMargin = 8.dp })
        }
        dlg = sheet(body).also { it.show() }
    }

    private fun extract(r: Row, dest: Uri) {
        progress.visibility = View.VISIBLE
        io.execute {
            val ok = runCatching {
                contentResolver.openOutputStream(dest)!!.use { out ->
                    val splits = r.ai.splitSourceDirs
                    if (splits.isNullOrEmpty()) File(r.ai.sourceDir).inputStream().use { it.copyTo(out, 1 shl 16) }
                    else ZipOutputStream(out).use { zip ->
                        (listOf(r.ai.sourceDir) + splits).forEach { path ->
                            zip.putNextEntry(ZipEntry(File(path).name))
                            File(path).inputStream().use { it.copyTo(zip, 1 shl 16) }
                            zip.closeEntry()
                        }
                    }
                }
            }.isSuccess
            runOnUiThread { progress.visibility = View.GONE; toast(if (ok) "APK guardado ✓" else "No se pudo extraer") }
        }
    }

    private inner class VH(v: View) : RecyclerView.ViewHolder(v)

    private inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = VH(LinearLayout(this@ApkManagerActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(-1, -2)
            setPadding(14.dp, 9.dp, 12.dp, 9.dp)
            background = RippleDrawable(ColorStateList.valueOf(cFill), null, ColorDrawable(Color.WHITE))
            addView(iconView(null, 42.dp).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 14.dp })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { textSize = 16f; setTextColor(cText); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(TextView(context).apply { textSize = 13f; setTextColor(cText2); maxLines = 1 })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(context).apply { setImageDrawable(dev.obed.miaulauncher.ui.Glyph(dev.obed.miaulauncher.ui.Glyph.Kind.CHEVRON, cSep, 0.12f)) }, LinearLayout.LayoutParams(14.dp, 14.dp))
        })

        override fun onBindViewHolder(h: VH, p: Int) {
            val r = shown[p]
            val row = h.itemView as LinearLayout
            (row.getChildAt(0) as ImageView).setImageDrawable(r.icon)
            val texts = row.getChildAt(1) as LinearLayout
            (texts.getChildAt(0) as TextView).text = r.label
            (texts.getChildAt(1) as TextView).text = "${r.version} · ${Formatter.formatShortFileSize(this@ApkManagerActivity, r.size)} · ${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(r.installed))}"
            row.setOnClickListener { manage(r) }
        }
    }

    /** Separadores finos que empiezan después del ícono, como en las listas de iOS. */
    private inner class Separators : RecyclerView.ItemDecoration() {
        private val paint = android.graphics.Paint().apply { color = cSep }
        override fun onDraw(c: android.graphics.Canvas, parent: RecyclerView, state: RecyclerView.State) {
            for (i in 0 until parent.childCount - 1) {
                val v = parent.getChildAt(i)
                val y = v.bottom + v.translationY
                c.drawRect(70.dp.toFloat(), y - 1, parent.width.toFloat(), y, paint)
            }
        }
    }
}
