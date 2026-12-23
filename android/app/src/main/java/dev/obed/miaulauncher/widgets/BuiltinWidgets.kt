package dev.obed.miaulauncher.widgets

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.provider.AlarmClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import dev.obed.miaulauncher.dialog
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.home.HomeBridges
import dev.obed.miaulauncher.home.HomeDeviceUi
import dev.obed.miaulauncher.notif.NotifStore
import dev.obed.miaulauncher.rounded
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val ES = Locale("es", "MX")

/** Reloj digital o analógico dibujado a mano; se actualiza con TIME_TICK (sin timers). */
class ClockWidget(ctx: Context, private val analog: Boolean) : View(ctx) {
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setShadowLayer(6f.dp, 0f, 2f.dp, 0x66000000)
    }
    private val small = Paint(big).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val hand = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND; setShadowLayer(4f.dp, 0f, 1f.dp, 0x66000000) }
    private val timeFmt = SimpleDateFormat("HH:mm", ES)
    private val dateFmt = SimpleDateFormat("EEEE, d 'de' MMMM", ES)
    private val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = invalidate()
    }

    init {
        setOnClickListener {
            runCatching {
                context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    ActivityOptions.makeScaleUpAnimation(this, 0, 0, width, height).toBundle())
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        androidx.core.content.ContextCompat.registerReceiver(context, tick, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        runCatching { context.unregisterReceiver(tick) }
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val now = Date()
        if (!analog) {
            big.textSize = min(height * 0.5f, width * 0.28f)
            small.textSize = big.textSize * 0.22f
            val cy = height * 0.52f
            c.drawText(timeFmt.format(now), width / 2f, cy, big)
            c.drawText(dateFmt.format(now).replaceFirstChar { it.titlecase(ES) }, width / 2f, cy + small.textSize * 1.8f, small)
            return
        }
        val r = min(width, height) * 0.42f
        val cx = width / 2f; val cy = height / 2f
        hand.style = Paint.Style.STROKE; hand.strokeWidth = 2f.dp
        c.drawCircle(cx, cy, r, hand)
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            val inner = if (i % 3 == 0) r * 0.82f else r * 0.9f
            c.drawLine(cx + (sin(a) * inner).toFloat(), cy - (cos(a) * inner).toFloat(), cx + (sin(a) * r * 0.97f).toFloat(), cy - (cos(a) * r * 0.97f).toFloat(), hand)
        }
        val cal = Calendar.getInstance()
        val m = cal.get(Calendar.MINUTE); val h = cal.get(Calendar.HOUR) + m / 60f
        fun drawHand(angleDeg: Double, len: Float, w: Float) {
            val a = Math.toRadians(angleDeg)
            hand.strokeWidth = w
            c.drawLine(cx, cy, cx + (sin(a) * len).toFloat(), cy - (cos(a) * len).toFloat(), hand)
        }
        drawHand(h * 30.0, r * 0.5f, 5f.dp)
        drawHand(m * 6.0, r * 0.75f, 3f.dp)
        hand.style = Paint.Style.FILL
        c.drawCircle(cx, cy, 4f.dp, hand)
    }
}

/** Panel base para widgets de lista (el cristal lo pone [WidgetFrame]). */
open class PanelWidget(ctx: Context, title: String) : FrameLayout(ctx) {
    protected val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    protected val titleView = TextView(ctx).apply {
        text = title; textSize = 13f; setTextColor(0xCCFFFFFF.toInt())
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(16.dp, 12.dp, 16.dp, 4.dp)
    }

    init {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(titleView)
        col.addView(ScrollView(ctx).apply { addView(list); isVerticalScrollBarEnabled = false; isFillViewport = true },
            LinearLayout.LayoutParams(-1, 0, 1f))
        addView(col, LayoutParams(-1, -1))
        setPadding(2.dp, 2.dp, 2.dp, 6.dp)
    }

    protected fun row(icon: android.graphics.drawable.Drawable?, line1: String, line2: String, onClick: () -> Unit): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14.dp, 7.dp, 14.dp, 7.dp)
            if (icon != null) addView(ImageView(context).apply { setImageDrawable(icon); setColorFilter(Color.WHITE) }, LinearLayout.LayoutParams(18.dp, 18.dp).apply { marginEnd = 10.dp })
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(context).apply { text = line1; textSize = 14f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (line2.isNotEmpty()) texts.addView(TextView(context).apply { text = line2; textSize = 12.5f; setTextColor(0xBBFFFFFF.toInt()); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            setOnClickListener { onClick() }
        }

    protected fun hint(text: String, onClick: (() -> Unit)? = null) {
        list.addView(TextView(context).apply {
            this.text = text; textSize = 13.5f; setTextColor(0xDDFFFFFF.toInt()); setPadding(14.dp, 10.dp, 14.dp, 10.dp)
            onClick?.let { c -> setOnClickListener { c() } }
        })
    }
}

/** Notificaciones (o solo mensajes) recientes. Toca para abrir. */
class NotificationsWidget(ctx: Context, private val messagesOnly: Boolean) :
    PanelWidget(ctx, if (messagesOnly) "Mensajes" else "Notificaciones") {
    private val l: () -> Unit = { render() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); NotifStore.observe(l); render() }
    override fun onDetachedFromWindow() { NotifStore.forget(l); super.onDetachedFromWindow() }

    private fun render() {
        list.removeAllViews()
        if (!NotifStore.hasAccess(context)) {
            hint("Toca para permitir el acceso a notificaciones") {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        val items = NotifStore.items.filter { !messagesOnly || it.isMessage }.take(12)
        if (items.isEmpty()) { hint(if (messagesOnly) "Sin mensajes nuevos" else "Todo al día ✨"); return }
        val pm = context.packageManager
        for (n in items) {
            val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(n.pkg, 0)).toString() }.getOrDefault(n.pkg)
            list.addView(row(n.icon?.loadDrawable(context), n.title.ifEmpty { app }, n.text) {
                runCatching { n.intent?.send() }
            })
        }
    }
}

/** Panel de Google Home: toca para encender/apagar, mantén presionado para el brillo. */
class HomeDevicesWidget(ctx: Context, private val onlyId: String?) : PanelWidget(ctx, "Google Home") {
    private val bridge = HomeBridges.bridge
    private val l: () -> Unit = { render() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); bridge.observe(l); render() }
    override fun onDetachedFromWindow() { bridge.forget(l); super.onDetachedFromWindow() }

    private fun render() {
        list.removeAllViews()
        if (!bridge.available) { hint(bridge.status); return }
        val devs = bridge.devices.filter { onlyId == null || it.id == onlyId }
        if (devs.isEmpty()) {
            hint("${bridge.status}\nToca para conectar tu cuenta de Google Home") { bridge.connect(force = true) }
            return
        }
        val grid = GridLayout(context).apply { columnCount = if (onlyId != null) 1 else 2; setPadding(8.dp, 4.dp, 8.dp, 4.dp) }
        devs.forEach { grid.addView(tile(it), GridLayout.LayoutParams().apply { width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(4.dp, 4.dp, 4.dp, 4.dp) }) }
        list.addView(grid)
    }

    private fun tile(d: HomeDeviceUi): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(12.dp, 10.dp, 12.dp, 10.dp)
        val on = d.on == true
        background = rounded(if (on) 0xCCFFB347.toInt() else 0x33FFFFFF, 16f)
        alpha = if (d.online) 1f else 0.5f
        val emoji = when (d.kind) { "light" -> "💡"; "plug" -> "🔌"; "switch" -> "🎚️"; "thermostat" -> "🌡️"; "sensor" -> "📟"; else -> "🏠" }
        addView(TextView(context).apply { text = "$emoji  ${d.name}"; textSize = 14f; setTextColor(if (on) Color.BLACK else Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        val sub = listOfNotNull(
            d.room.ifEmpty { null },
            d.reading,
            d.on?.let { if (it) "Encendido" else "Apagado" },
            d.level?.takeIf { on }?.let { "$it %" },
            if (!d.online) "Sin conexión" else null,
        ).joinToString(" · ")
        addView(TextView(context).apply { text = sub; textSize = 12f; setTextColor(if (on) 0xAA000000.toInt() else 0xAAFFFFFF.toInt()); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (d.on != null) setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); bridge.toggle(d.id) }
        if (d.level != null) setOnLongClickListener { brightness(d); true }
    }

    private fun brightness(d: HomeDeviceUi) {
        val label = TextView(context).apply { text = "${d.level} %"; gravity = Gravity.CENTER; textSize = 18f }
        val bar = SeekBar(context).apply {
            max = 100; progress = d.level ?: 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { label.text = "$p %" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar) = bridge.setLevel(d.id, s.progress.coerceAtLeast(1))
            })
        }
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 16.dp, 24.dp, 0); addView(label); addView(bar) }
        context.dialog().setTitle(d.name).setView(col).setPositiveButton("Listo", null).show()
    }
}
