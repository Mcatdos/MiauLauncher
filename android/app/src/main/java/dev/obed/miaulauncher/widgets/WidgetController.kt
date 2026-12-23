package dev.obed.miaulauncher.widgets

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import dev.obed.miaulauncher.dialog
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.home.HomeBridges
import dev.obed.miaulauncher.toast
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Envoltorio de cualquier widget: le da cristal (widgets propios) o esquinas redondeadas con borde
 * especular (widgets de Android), detecta el toque largo encima (los AppWidget se comen los toques) y
 * en modo edición dibuja el botón (−) y el tirador de tamaño, que giran con el widget.
 */
class WidgetFrame(ctx: Context) : FrameLayout(ctx) {
    var onLongPress: (() -> Unit)? = null
    var onSized: ((Int, Int) -> Unit)? = null
    var onLiftDrag: ((View) -> Unit)? = null
    var onRemove: (() -> Unit)? = null
    var onResize: ((phase: Int, dx: Float, dy: Float) -> Unit)? = null
    var editMode = false; set(v) { if (field != v) { field = v; invalidate() } }

    /** Contenido recortado (el marco de fuera queda libre para dibujar los adornos de edición). */
    val inner = dev.obed.miaulauncher.ui.GlassFrame(ctx, dev.obed.miaulauncher.ui.Glass.Material.THIN, 24f.dp)
    private val anchor = RectF()
    private var fired = false
    private var lifted = false
    private var resizing = false
    private var dx = 0f
    private var dy = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val long = Runnable {
        fired = true
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onLongPress?.invoke()
    }

    init {
        clipChildren = false
        setWillNotDraw(false)
        addView(inner, LayoutParams(-1, -1).apply { setMargins(7.dp, 7.dp, 7.dp, 7.dp) })
    }

    /** Widgets de Android traen su propio fondo: solo se redondean y se les pone el canto de luz. */
    fun setGlass(on: Boolean) {
        if (!on) inner.background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        else inner.background = inner.glass
    }

    fun setContent(v: View) {
        inner.removeAllViews()
        inner.addView(v, LayoutParams(-1, -1))
    }

    private fun hitAnchor() = anchor.apply { set(7f.dp, 7f.dp, width - 7f.dp, height - 7f.dp) }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (editMode) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { fired = false; lifted = false; dx = e.x; dy = e.y; postDelayed(long, ViewConfiguration.getLongPressTimeout().toLong()) }
            MotionEvent.ACTION_MOVE -> if (!fired && (abs(e.x - dx) > slop || abs(e.y - dy) > slop)) removeCallbacks(long)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(long)
        }
        return fired
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val a = hitAnchor()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx = e.x; dy = e.y; lifted = false; resizing = false
                if (editMode) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (dev.obed.miaulauncher.ui.EditDecor.hitsMinus(a, e.x, e.y)) { onRemove?.invoke(); return true }
                    if (onResize != null && dev.obed.miaulauncher.ui.EditDecor.hitsResize(a, e.x, e.y)) { resizing = true; onResize?.invoke(0, 0f, 0f); return true }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (resizing) { onResize?.invoke(1, e.x - dx, e.y - dy); return true }
                val d = kotlin.math.hypot(e.x - dx, e.y - dy)
                if (!lifted && ((fired && d > 10.dp) || (editMode && d > slop))) { lifted = true; onLiftDrag?.invoke(this) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(long)
                if (resizing) { resizing = false; onResize?.invoke(if (e.actionMasked == MotionEvent.ACTION_UP) 2 else 3, e.x - dx, e.y - dy) }
                fired = false
            }
        }
        return fired || editMode || super.onTouchEvent(e)
    }

    override fun dispatchDraw(c: android.graphics.Canvas) {
        super.dispatchDraw(c)
        if (editMode) {
            val amt = dev.obed.miaulauncher.ui.Jiggle.amplitude.coerceAtLeast(0.35f)
            val a = hitAnchor()
            dev.obed.miaulauncher.ui.EditDecor.drawMinus(c, a, amt)
            if (onResize != null) dev.obed.miaulauncher.ui.EditDecor.drawResize(c, a, amt)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) onSized?.invoke(w - 14.dp, h - 14.dp)
    }
}

/**
 * Widgets reales de Android (AppWidgetHost) + widgets propios.
 * Las vistas de AppWidget se guardan en caché para no recrearlas cada vez que se redibuja el escritorio.
 */
class WidgetController(private val act: FragmentActivity, private val onPicked: (kind: JSONObject, w: Int, h: Int) -> Unit) {
    val manager: AppWidgetManager = AppWidgetManager.getInstance(act)
    val host = AppWidgetHost(act, HOST_ID)
    private val cache = HashMap<Long, WidgetFrame>()
    private var pending: Pair<Int, AppWidgetProviderInfo>? = null
    private var cellPx: Pair<Float, Float> = 160f to 180f
    private var cols = 4

    private val bindLauncher: ActivityResultLauncher<Intent> =
        act.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val (id, info) = pending ?: return@registerForActivityResult
            if (r.resultCode == Activity.RESULT_OK) configureOrAdd(id, info) else { host.deleteAppWidgetId(id); pending = null }
        }

    fun setCellSize(w: Float, h: Float, cols: Int) { cellPx = w to h; this.cols = cols }

    fun start() = runCatching { host.startListening() }
    fun stop() = runCatching { host.stopListening() }

    fun release(ids: List<Int>) = ids.forEach { id ->
        host.deleteAppWidgetId(id)
        cache.entries.removeAll { (it.value.inner.getChildAt(0) as? AppWidgetHostView)?.appWidgetId == id }
    }

    /** Suelta las vistas de widgets que ya no están en el escritorio (los propios no pasan por [release]). */
    fun retain(ids: Set<Long>) = cache.keys.retainAll(ids)

    /** Vista para un widget del escritorio. */
    fun viewFor(itemId: Long, kind: JSONObject, onLong: () -> Unit): WidgetFrame {
        val frame = cache.getOrPut(itemId) {
            WidgetFrame(act).apply {
                val type = kind.optString("type")
                setGlass(type != "android")
                val child: View = when (kind.optString("type")) {
                    "android" -> androidView(kind.getInt("app_widget_id"))
                    "clock" -> ClockWidget(act, kind.optString("style") == "analog")
                    "notifications" -> NotificationsWidget(act, false)
                    "messages" -> NotificationsWidget(act, true)
                    "home_device" -> HomeDevicesWidget(act, kind.optString("device_id"))
                    "home_devices" -> HomeDevicesWidget(act, null)
                    else -> TextView(act).apply { text = "Widget desconocido" }
                }
                setContent(child)
            }
        }
        frame.onLongPress = onLong
        (frame.parent as? ViewGroup)?.removeView(frame)
        return frame
    }

    private fun androidView(id: Int): View {
        val info = manager.getAppWidgetInfo(id) ?: return TextView(act).apply { text = "Widget no disponible"; setTextColor(-1) }
        val v = host.createView(act.applicationContext, id, info)
        v.setPadding(0, 0, 0, 0)
        return v.also { hv ->
            hv.post {
                ((hv.parent as? View)?.parent as? WidgetFrame)?.onSized = { w, h -> updateSize(hv, w, h) }
                if (hv.width > 0) updateSize(hv, hv.width, hv.height)
            }
        }
    }

    private fun updateSize(v: AppWidgetHostView, wPx: Int, hPx: Int) {
        val d = act.resources.displayMetrics.density
        val w = wPx / d; val h = hPx / d
        if (Build.VERSION.SDK_INT >= 31) v.updateAppWidgetSize(Bundle(), listOf(SizeF(w, h)))
        else @Suppress("DEPRECATION") v.updateAppWidgetSize(null, w.toInt(), h.toInt(), w.toInt(), h.toInt())
    }

    // ---------------- Selector ----------------

    private sealed class Entry(val title: String, val subtitle: String) {
        class Builtin(title: String, subtitle: String, val kind: JSONObject, val w: Int, val h: Int) : Entry(title, subtitle)
        class Provider(title: String, subtitle: String, val info: AppWidgetProviderInfo) : Entry(title, subtitle)
    }

    fun showPicker() {
        val pm = act.packageManager
        val builtins = listOf(
            Entry.Builtin("Reloj digital", "MiauLauncher · 4×2", JSONObject().put("type", "clock").put("style", "digital"), 4, 2),
            Entry.Builtin("Reloj analógico", "MiauLauncher · 2×2", JSONObject().put("type", "clock").put("style", "analog"), 2, 2),
            Entry.Builtin("Notificaciones", "MiauLauncher · 4×3", JSONObject().put("type", "notifications"), 4, 3),
            Entry.Builtin("Mensajes", "MiauLauncher · 4×2", JSONObject().put("type", "messages"), 4, 2),
            Entry.Builtin("Google Home", "Dispositivos del hogar · 4×3", JSONObject().put("type", "home_devices"), 4, 3),
        )
        val providers = manager.installedProviders.map { info ->
            val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString() }.getOrDefault(info.provider.packageName)
            val (w, h) = spanFor(info)
            Entry.Provider(info.loadLabel(pm) ?: app, "$app · $w×$h", info)
        }.sortedWith(compareBy({ it.subtitle.lowercase() }, { it.title.lowercase() }))
        val all: List<Entry> = builtins + providers

        val adapter = object : BaseAdapter() {
            override fun getCount() = all.size
            override fun getItem(p: Int) = all[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                val e = all[p]
                val row = (convert as? LinearLayout) ?: LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(20.dp, 10.dp, 20.dp, 10.dp)
                    addView(ImageView(act), LinearLayout.LayoutParams(36.dp, 36.dp).apply { marginEnd = 14.dp })
                    addView(LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(TextView(act).apply { textSize = 15f })
                        addView(TextView(act).apply { textSize = 12f; alpha = 0.7f })
                    })
                }
                val icon: Drawable? = when (e) {
                    is Entry.Provider -> runCatching { e.info.loadIcon(act, act.resources.displayMetrics.densityDpi) }.getOrNull()
                    is Entry.Builtin -> act.getDrawable(dev.obed.miaulauncher.R.mipmap.ic_launcher)
                }
                (row.getChildAt(0) as ImageView).setImageDrawable(icon)
                val texts = row.getChildAt(1) as LinearLayout
                (texts.getChildAt(0) as TextView).text = e.title
                (texts.getChildAt(1) as TextView).text = e.subtitle
                return row
            }
        }
        act.dialog().setTitle("Añadir widget").setAdapter(adapter) { _, i ->
            when (val e = all[i]) {
                is Entry.Builtin -> {
                    if (e.kind.optString("type") == "home_devices") HomeBridges.bridge.connect()
                    onPicked(e.kind, e.w, e.h)
                }
                is Entry.Provider -> bind(e.info)
            }
        }.show()
    }

    private fun spanFor(info: AppWidgetProviderInfo): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 31 && info.targetCellWidth > 0) return info.targetCellWidth.coerceAtMost(cols) to info.targetCellHeight.coerceAtLeast(1)
        val (cw, ch) = cellPx
        val w = ceil(info.minWidth / cw).toInt().coerceIn(1, cols)
        val h = ceil(info.minHeight / ch).toInt().coerceIn(1, 8)
        return w to h
    }

    private fun bind(info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pending = id to info
        if (manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            configureOrAdd(id, info)
        } else {
            // El sistema pregunta una vez "¿Permitir que MiauLauncher cree widgets?"
            bindLauncher.launch(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile))
        }
    }

    private fun configureOrAdd(id: Int, info: AppWidgetProviderInfo) {
        if (info.configure != null) {
            try {
                host.startAppWidgetConfigureActivityForResult(act, id, 0, REQ_CONFIGURE, null)
                return
            } catch (e: Exception) {
                act.toast("El widget no se pudo configurar")
            }
        }
        add(id, info)
    }

    /** Llamar desde onActivityResult de la Activity. */
    fun onConfigureResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != REQ_CONFIGURE) return false
        val (id, info) = pending ?: return true
        if (resultCode == Activity.RESULT_OK) add(id, info) else { host.deleteAppWidgetId(id); pending = null }
        return true
    }

    private fun add(id: Int, info: AppWidgetProviderInfo) {
        pending = null
        val (w, h) = spanFor(info)
        onPicked(JSONObject().put("type", "android").put("app_widget_id", id).put("provider", info.provider.flattenToString()), w, h)
    }

    @Suppress("unused")
    private fun providerOf(s: String) = ComponentName.unflattenFromString(s)

    companion object {
        const val HOST_ID = 0x4D494155 // "MIAU"
        const val REQ_CONFIGURE = 4101
    }
}
