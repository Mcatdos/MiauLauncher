package dev.obed.miaulauncher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import dev.obed.miaulauncher.R
import dev.obed.miaulauncher.dp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Natsuki Pet viviendo en el escritorio, detrás de los íconos. Mismo comportamiento que la de
 * escritorio (paseos a saltitos, brincos, piruetas, aplastarse al caer, agarrarla de donde le picas y
 * columpiarla), pero la gravedad sale del acelerómetro: si inclinas el teléfono se cae hacia ese lado,
 * y si lo sacudes sale volando y rebota en los bordes.
 *
 * La física es un solo cuerpo rígido (caja con giro) contra los bordes, con pasos fijos de 1/240 s.
 * shortcut: la de escritorio usa una silueta de 6 cajas (box2d-lite); una caja basta en un celular.
 * Sin moverse no dibuja nada (0 % de CPU); el acelerómetro solo escucha con el launcher a la vista.
 */
@SuppressLint("ViewConstructor")
class NatsukiPet(ctx: Context, private val floorOf: () -> Float) : FrameLayout(ctx), SensorEventListener {
    private enum class St { GROUND, CROUCH, AIR, LAND, PHYS }

    private val happy: Bitmap
    private val pout: Bitmap
    private var sprite: Bitmap
    private val sw: Float; private val sh: Float
    /** Escala respecto al sprite original (159 px de alto), para usar las constantes de la de escritorio. */
    private val k: Float
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val rnd = Random(SystemClock.uptimeMillis())

    // Estado común: centro del sprite, velocidad, ángulo (rad) y giro (rad/s).
    private var st = St.GROUND
    private var stT = 0f
    private var cx = -1f; private var cy = 0f
    private var vx = 0f; private var vy = 0f
    private var ang = 0f; private var spin = 0f
    private var facing = -1
    private var sx = 1f; private var sy = 1f

    // Saltitos
    private var hopsLeft = 0; private var hopVx = 0f; private var hopVy = 0f; private var hopSpin = 0f
    private var alternate = false

    // Golpe de caricatura: resorte que aplasta y estira en la dirección del golpe.
    private var sq = 0f; private var sqV = 0f; private var sqPhi = 0f

    // Agarre: punto local del cuerpo que sigue al dedo.
    private var held = false
    private var ax = 0f; private var ay = 0f
    private var tx = 0f; private var ty = 0f
    private var pressSt = St.GROUND; private var pressX = 0f; private var pressY = 0f
    private var pressT = 0L; private var moved = false
    private var lastTapT = 0L; private var lastTapX = 0f; private var lastTapY = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    // Reposo en modo física
    private var restT = 0f
    private var sleeping = false

    // Sensor: gravedad (filtrada) y aceleración del teléfono, ya en ejes de la pantalla (m/s²).
    private val sensors = ctx.getSystemService(SensorManager::class.java)
    private var gx = 0f; private var gy = G_EARTH; private var lx = 0f; private var ly = 0f
    private var sleepGx = 0f; private var sleepGy = G_EARTH
    private var listening = false
    private var lastHaptic = 0L

    private var running = false
    private var lastFrame = 0L
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(t: Long) {
            if (!running) return
            val dt = if (lastFrame == 0L) 1 / 60f else ((t - lastFrame) / 1e9f).coerceIn(0f, 1 / 20f)
            lastFrame = t
            step(dt)
            place()
            if (running) Choreographer.getInstance().postFrameCallback(this)
        }
    }
    private val behave = Runnable { doBehavior() }

    /** Solo este cuadro se redibuja y se mueve: con una vista de pantalla completa, cada paso suyo repintaba todo. */
    private val body = object : View(ctx) { override fun onDraw(c: Canvas) = drawPet(c) }
    private val box: Int

    private fun place() {
        body.translationX = cx - box / 2f; body.translationY = cy - box / 2f
        body.invalidate()
    }

    /** El dock cambió de tamaño o de sitio: si está parada, sigue de pie sobre él. */
    fun floorChanged() { if (st == St.GROUND && !running && cx >= 0f) { cy = floor() - sh / 2f; place() } }

    init {
        val opts = BitmapFactory.Options().apply { inScaled = false }
        val h = 104.dp
        fun load(id: Int) = BitmapFactory.decodeResource(resources, id, opts).let { b ->
            Bitmap.createScaledBitmap(b, (b.width * h.toFloat() / b.height).toInt(), h, true).also { if (it !== b) b.recycle() }
        }
        happy = load(R.drawable.natsuki_happy)
        pout = load(R.drawable.natsuki_pout)
        sprite = happy
        sw = max(happy.width, pout.width).toFloat(); sh = max(happy.height, pout.height).toFloat()
        k = sh / 159f
        box = (sh * 2f).toInt()
        addView(body, LayoutParams(box, box))
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // ---------------- Ciclo de vida ----------------

    fun resume() {
        if (!listening) {
            sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME); listening = true }
        }
        if (st == St.PHYS || st != St.GROUND) frameOn() else schedule()
    }

    fun pause() {
        if (listening) { sensors?.unregisterListener(this); listening = false }
        if (held) release()
        frameOff()
        removeCallbacks(behave)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (cx < 0f) { cx = w * (0.25f + 0.5f * rnd.nextFloat()); cy = floor() - sh / 2f }
        if (st == St.GROUND) cy = floor() - sh / 2f
        place()
    }

    private fun floor() = floorOf().takeIf { it > sh } ?: height.toFloat()

    private fun frameOn() {
        sleeping = false
        if (running || !isAttachedToWindow) return
        running = true; lastFrame = 0L
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun frameOff() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frame)
    }

    private fun schedule() {
        removeCallbacks(behave)
        postDelayed(behave, (3000 + rnd.nextInt(6000)).toLong())
    }

    // ---------------- Sensor ----------------

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        // Ejes del teléfono (x derecha, y arriba) → pantalla (x derecha, y abajo), según la rotación.
        var x = -e.values[0]; var y = e.values[1]
        when (display?.rotation) {
            Surface.ROTATION_90 -> { val t = x; x = -y; y = t }
            Surface.ROTATION_180 -> { x = -x; y = -y }
            Surface.ROTATION_270 -> { val t = x; x = y; y = -t }
        }
        // Filtro paso bajo: lo lento es la gravedad (inclinación), lo rápido son las sacudidas.
        gx += (x - gx) * 0.12f; gy += (y - gy) * 0.12f
        lx = x - gx; ly = y - gy
        val shake = hypot(lx, ly)
        when {
            held -> Unit
            st == St.PHYS -> if (sleeping && (shake > 1.5f || hypot(gx - sleepGx, gy - sleepGy) > 1.2f)) { restT = 0f; frameOn() }
            shake > SHAKE || (st == St.GROUND && !gravityDown()) -> startPhysics(vx, vy, spin)
        }
    }

    /** La gravedad en el plano de la pantalla; si el teléfono está acostado, «abajo» de siempre. */
    private fun gravity(): Pair<Float, Float> {
        val m = hypot(gx, gy)
        return if (m < 2.5f) 0f to G_EARTH else gx to gy
    }

    private fun gravityDown(): Boolean { val (x, y) = gravity(); return y > 0.8f * hypot(x, y) }

    // ---------------- Comportamiento (igual que en el escritorio) ----------------

    private fun doBehavior() {
        if (st != St.GROUND || held) return schedule()
        val r = rnd.nextFloat()
        val d0 = if (rnd.nextBoolean()) -1 else 1
        val margin = 120f * k
        val dir = (if (cx < margin + sw) 1 else if (cx > width - margin - sw) -1 else d0).toFloat()
        when {
            r < 0.5f -> startHops(2 + rnd.nextInt(4), dir * 230f * k, -520f * k, 0f) // caminar a saltitos
            r < 0.7f -> startHops(2 + rnd.nextInt(2), 0f, -430f * k, 0f) // rebotar en su lugar
            r < 0.85f -> startHops(1, dir * 160f * k, -980f * k, 0f) // brinco grande
            else -> startHops(1, dir * 60f * k, -900f * k, dir * 360f) // pirueta
        }
    }

    private fun startHops(n: Int, hvx: Float, hvy: Float, spinDeg: Float, alt: Boolean = false) {
        if (st == St.PHYS) return
        hopsLeft = if (st == St.AIR) n + 1 else n
        hopVx = hvx; hopVy = hvy; hopSpin = spinDeg; alternate = alt
        if (hvx > 0) facing = 1 else if (hvx < 0) facing = -1
        if (st == St.GROUND || st == St.LAND) { st = St.CROUCH; stT = 0f }
        removeCallbacks(behave)
        frameOn()
    }

    private fun pirouette() = startHops(1, 0f, -950f * k, facing * 360f)

    private fun ease(t: Float) = 1f - (1f - t) * (1f - t)

    private fun step(dt: Float) {
        stepSquash(dt)
        stT += dt
        val gnd = floor() - sh / 2f
        val grav = 2600f * k
        when (st) {
            St.PHYS -> stepPhysics(dt)
            St.CROUCH -> {
                val t = min(stT / 0.11f, 1f)
                sy = 1f - 0.2f * ease(t); sx = 1f + 0.12f * ease(t); cy = gnd
                if (t >= 1f) {
                    vx = hopVx; vy = hopVy
                    val flight = 2f * -vy / grav
                    spin = if (flight > 0f) Math.toRadians(hopSpin.toDouble()).toFloat() / flight else 0f
                    sprite = happy; st = St.AIR; stT = 0f
                }
            }
            St.AIR -> {
                vy += grav * dt; cx += vx * dt; cy += vy * dt; ang += spin * dt
                val s = 1f + min(abs(vy) / (7000f * k), 0.14f); sy = s; sx = 1f / s
                val half = sw / 2f
                if (cx - half < 0f) { impact(-1f, 0f, abs(vx)); cx = half; vx = abs(vx) * 0.5f; hopVx = abs(hopVx); facing = 1 }
                if (cx + half > width) { impact(1f, 0f, abs(vx)); cx = width - half; vx = -abs(vx) * 0.5f; hopVx = -abs(hopVx); facing = -1 }
                if (cy - sh / 2f < 0f && vy < 0f) { impact(0f, -1f, abs(vy)); vy = abs(vy) * 0.3f }
                if (cy >= gnd && vy > 0f) { cy = gnd; ang = 0f; spin = 0f; vx = 0f; st = St.LAND; stT = 0f }
            }
            St.LAND -> {
                val t = min(stT / 0.16f, 1f)
                val s = 0.22f * (1f - ease(t)); sy = 1f - s; sx = 1f + s * 0.6f; cy = gnd
                if (t >= 1f) {
                    sx = 1f; sy = 1f
                    hopsLeft--
                    if (hopsLeft > 0) {
                        st = St.CROUCH; stT = 0f
                        if (alternate) { hopSpin = -hopSpin; facing = -facing }
                        if (hopVx != 0f) {
                            if (cx - sw / 2f < 40f * k) hopVx = abs(hopVx)
                            if (cx + sw / 2f > width - 40f * k) hopVx = -abs(hopVx)
                            facing = if (hopVx > 0) 1 else -1
                        }
                    } else {
                        hopsLeft = 0; alternate = false; st = St.GROUND; stT = 0f
                        sprite = if (rnd.nextInt(4) == 0) happy else pout
                    }
                }
            }
            St.GROUND -> {
                sx = 1f; sy = 1f; ang = 0f; cy = gnd
                if (sq == 0f && sqV == 0f) { frameOff(); schedule() }
            }
        }
    }

    // ---------------- Física de cuerpo rígido ----------------

    private val bw get() = sw * 0.8f
    private val inertia get() = (bw * bw + sh * sh) / 12f

    private fun startPhysics(v0x: Float, v0y: Float, w0: Float) {
        val wasPhys = st == St.PHYS
        st = St.PHYS; hopsLeft = 0; alternate = false; sx = 1f; sy = 1f
        if (!wasPhys) { vx = v0x; vy = v0y; spin = w0 }
        restT = 0f
        removeCallbacks(behave)
        frameOn()
    }

    private fun stepPhysics(dt: Float) {
        val (gxs, gys) = gravity()
        // m/s² → px/s²: la gravedad normal da la misma caída que la de escritorio.
        val px = 2600f * k / G_EARTH
        val fx = (gxs + lx * SHAKE_GAIN) * px
        val fy = (gys + ly * SHAKE_GAIN) * px
        val n = max(1, (dt / SUB).toInt())
        val h = dt / n
        var contact = false
        repeat(n) {
            vx += fx * h; vy += fy * h
            if (held) {
                // Resorte amortiguado del punto agarrado hacia el dedo: cuelga y se columpia.
                val c = cos(ang); val s = sin(ang)
                val rx = ax * c - ay * s; val ry = ax * s + ay * c
                val pvx = vx - spin * ry; val pvy = vy + spin * rx
                val ex = tx - (cx + rx); val ey = ty - (cy + ry)
                val ux = GRAB_K * ex - GRAB_C * pvx; val uy = GRAB_K * ey - GRAB_C * pvy
                vx += ux * h; vy += uy * h
                spin += (rx * uy - ry * ux) / inertia * h
                spin *= exp(-2.5f * h)
            }
            vx *= exp(-0.15f * h); vy *= exp(-0.15f * h); spin *= exp(-0.4f * h)
            cx += vx * h; cy += vy * h; ang += spin * h
            if (collide()) contact = true
        }
        if (held) { restT = 0f; return }
        // ¿Ya se quedó quieta?
        if (contact && hypot(vx, vy) < 40f * k && abs(spin) < 0.6f) restT += dt else restT = 0f
        if (restT > 0.3f) {
            if (gravityDown() && cy + sh / 2f > floor() - sh * 0.6f) {
                // De pie otra vez, con su aplastón de aterrizaje.
                ang = 0f; spin = 0f; vx = 0f; vy = 0f
                cy = floor() - sh / 2f; cx = cx.coerceIn(sw / 2f, width - sw / 2f)
                st = St.LAND; stT = 0f; sprite = happy
            } else {
                // Recargada en otro borde (teléfono inclinado): duerme hasta que el sensor cambie.
                vx = 0f; vy = 0f; spin = 0f
                sleepGx = gx; sleepGy = gy
                sleeping = true; frameOff()
            }
        }
    }

    /** Choque de las 4 esquinas de la caja contra los bordes (impulso con rebote y fricción). */
    private fun collide(): Boolean {
        val c = cos(ang); val s = sin(ang)
        val hx = bw / 2f; val hy = sh / 2f
        val l = 0f; val t = 0f; val r = width.toFloat(); val b = floor()
        var hit = false
        for (i in 0 until 4) {
            val lxp = if (i == 0 || i == 3) -hx else hx
            val lyp = if (i < 2) -hy else hy
            val rx = lxp * c - lyp * s; val ry = lxp * s + lyp * c
            val px = cx + rx; val py = cy + ry
            var nx = 0f; var ny = 0f; var pen = 0f
            when {
                px < l -> { nx = 1f; pen = l - px }
                px > r -> { nx = -1f; pen = px - r }
                py < t -> { ny = 1f; pen = t - py }
                py > b -> { ny = -1f; pen = py - b }
                else -> continue
            }
            hit = true
            cx += nx * pen; cy += ny * pen
            val pvx = vx - spin * ry; val pvy = vy + spin * rx
            val vn = pvx * nx + pvy * ny
            if (vn >= 0f) continue
            val rn = rx * ny - ry * nx
            val j = -(1f + BOUNCE) * vn / (1f + rn * rn / inertia)
            vx += j * nx; vy += j * ny; spin += rn * j / inertia
            // Fricción (Coulomb) en la dirección tangente
            val tx2 = -ny; val ty2 = nx
            val vt = (vx - spin * ry) * tx2 + (vy + spin * rx) * ty2
            val rt = rx * ty2 - ry * tx2
            val jt = (-vt / (1f + rt * rt / inertia)).coerceIn(-FRICTION * j, FRICTION * j)
            vx += jt * tx2; vy += jt * ty2; spin += rt * jt / inertia
            impact(-nx, -ny, -vn)
        }
        return hit
    }

    private fun impact(nx: Float, ny: Float, strength: Float) {
        val s = strength / k
        if (s < 140f) return
        val amount = (s / 2000f * 0.36f).coerceIn(0.07f, 0.36f)
        if (amount >= sq) { sq = amount; sqV = 0f; sqPhi = atan2(ny, nx) }
        if (s > 450f) sprite = pout // ¡auch!
        val now = SystemClock.uptimeMillis()
        if (s > 900f && !held && now - lastHaptic > 150) { lastHaptic = now; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        frameOn()
    }

    /** Resorte con rebotito: se aplasta, se estira de más y vuelve. */
    private fun stepSquash(dt: Float) {
        if (sq == 0f && sqV == 0f) return
        val n = max(1, (dt / 0.004f).toInt()); val h = dt / n
        repeat(n) { sqV += (-sq * 520f - sqV * 13f) * h; sq += sqV * h }
        if (abs(sq) < 0.003f && abs(sqV) < 0.08f) { sq = 0f; sqV = 0f }
    }

    // ---------------- Dedo ----------------

    /** ¿El dedo cae sobre ella (en lo pintado, con un poco de margen)? Coordenadas de esta vista. */
    fun hits(x: Float, y: Float): Boolean {
        if (cx < 0f) return false
        val r = 10f.dp
        return listOf(0f to 0f, r to 0f, -r to 0f, 0f to r, 0f to -r).any { (dx, dy) -> opaqueAt(x + dx, y + dy) }
    }

    private fun toLocal(x: Float, y: Float): Pair<Float, Float> {
        val c = cos(-ang); val s = sin(-ang)
        val dx = x - cx; val dy = y - cy
        return (dx * c - dy * s) to (dx * s + dy * c)
    }

    private fun opaqueAt(x: Float, y: Float): Boolean {
        val (lx2, ly2) = toLocal(x, y)
        val flip = if (facing > 0) -1f else 1f
        val bx = (lx2 * flip + sprite.width / 2f).toInt(); val by = (ly2 + sprite.height / 2f).toInt()
        if (bx !in 0 until sprite.width || by !in 0 until sprite.height) return false
        return (sprite.getPixel(bx, by) ushr 24) > 40
    }

    val holding get() = held

    /** Recibe el gesto completo (el launcher se lo pasa si empezó sobre ella). Coordenadas de esta vista. */
    fun touch(e: MotionEvent, x: Float, y: Float) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val now = SystemClock.uptimeMillis()
                if (now - lastTapT < 350 && hypot(x - lastTapX, y - lastTapY) < 24f.dp && st != St.PHYS) {
                    lastTapT = 0L; pirouette(); return
                }
                lastTapT = now; lastTapX = x; lastTapY = y
                pressSt = st; pressX = cx; pressY = cy; pressT = now; moved = false
                parent?.requestDisallowInterceptTouchEvent(true)
                // La agarras de donde le picaste; si iba en el aire, sigue con su vuelo.
                startPhysics(if (st == St.AIR) vx else 0f, if (st == St.AIR) vy else 0f, if (st == St.AIR) spin else 0f)
                val (l1, l2) = toLocal(x, y); ax = l1; ay = l2
                tx = x; ty = y
                held = true; sprite = pout
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!held) return
                if (hypot(x - lastTapX, y - lastTapY) > slop) moved = true
                tx = x; ty = y
            }
            MotionEvent.ACTION_UP -> {
                if (!held) return
                val click = !moved && SystemClock.uptimeMillis() - pressT < 300
                if (click && (pressSt == St.GROUND || pressSt == St.LAND)) {
                    // Toque estando parada: saltito, sin física.
                    held = false
                    cx = pressX; cy = pressY; ang = 0f; vx = 0f; vy = 0f; spin = 0f
                    st = St.GROUND; sprite = happy
                    startHops(1, 0f, -380f * k, 0f)
                } else release()
            }
            MotionEvent.ACTION_CANCEL -> release()
        }
    }

    private fun release() {
        held = false
        // Se suelta con la velocidad que traía (aventarla), con un tope como en el escritorio.
        val v = hypot(vx, vy); val maxV = 3200f * k
        if (v > maxV) { vx *= maxV / v; vy *= maxV / v }
        sprite = happy
        restT = 0f
        frameOn()
    }

    // ---------------- Dibujo ----------------

    private fun drawPet(c: Canvas) {
        if (cx < 0f) return
        val o = box / 2f // su centro, dentro de su cuadro
        val flip = if (facing > 0) -1f else 1f
        val b = sprite
        c.save()
        if (st == St.PHYS || st == St.AIR) {
            c.translate(o, o)
            if (sq != 0f) {
                val deg = Math.toDegrees(sqPhi.toDouble()).toFloat()
                c.rotate(deg); c.scale(1f - sq, 1f + sq * 0.5f); c.rotate(-deg)
            }
            c.rotate(Math.toDegrees(ang.toDouble()).toFloat())
            c.scale(sx * flip, sy)
            c.drawBitmap(b, -b.width / 2f, -b.height / 2f, paint)
        } else {
            // En el piso se aplasta desde los pies.
            c.translate(o, o + sh / 2f)
            c.scale(sx * flip * (1f + sq * 0.6f), sy * (1f - sq))
            c.drawBitmap(b, -b.width / 2f, -b.height.toFloat(), paint)
        }
        c.restore()
    }

    override fun onDetachedFromWindow() { pause(); super.onDetachedFromWindow() }

    private companion object {
        const val G_EARTH = 9.81f
        const val SUB = 1f / 240f
        const val SHAKE = 7f // m/s² de sacudida para salir volando
        const val SHAKE_GAIN = 3f // las sacudidas empujan más que la gravedad
        const val GRAB_K = 1600f
        const val GRAB_C = 40f
        const val BOUNCE = 0.45f
        const val FRICTION = 0.5f
    }
}
