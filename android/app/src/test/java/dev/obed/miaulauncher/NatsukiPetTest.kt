package dev.obed.miaulauncher

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import dev.obed.miaulauncher.ui.NatsukiPet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.hypot

/** Simula la física de Natsuki sin teléfono: rebotes dentro de la pantalla, agarre y gravedad del sensor. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NatsukiPetTest {
    private val w = 720; private val h = 1600; private val floor = 1400f

    private fun pet() = NatsukiPet(ApplicationProvider.getApplicationContext()) { floor }.apply {
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
    }

    private fun NatsukiPet.f(name: String): Float = javaClass.getDeclaredField(name).apply { isAccessible = true }.getFloat(this)
    private fun NatsukiPet.set(name: String, v: Float) = javaClass.getDeclaredField(name).apply { isAccessible = true }.setFloat(this, v)
    private fun NatsukiPet.state(): String = javaClass.getDeclaredField("st").apply { isAccessible = true }.get(this).toString()
    private fun NatsukiPet.call(name: String, vararg a: Any) {
        val m = javaClass.declaredMethods.first { it.name == name && it.parameterCount == a.size }
        m.isAccessible = true; m.invoke(this, *a)
    }
    private fun NatsukiPet.step(seconds: Float, check: (NatsukiPet) -> Unit = {}) {
        repeat((seconds * 60).toInt()) { call("step", 1 / 60f); check(this) }
    }
    private fun NatsukiPet.touch(action: Int, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.obtain(t, t, action, x, y, 0), x, y)
    }

    private fun inside(p: NatsukiPet) {
        val cx = p.f("cx"); val cy = p.f("cy")
        assertFalse("NaN", cx.isNaN() || cy.isNaN())
        assertTrue("x fuera: $cx", cx in 0f..w.toFloat())
        assertTrue("y fuera: $cy", cy in 0f..floor)
    }

    @Test fun thrownHardBouncesInsideAndStandsUpOnTheFloor() {
        val p = pet()
        p.call("startPhysics", 3000f, -2500f, 12f)
        p.step(12f, ::inside)
        assertTrue("debería volver al piso, está en ${p.state()}", p.state() == "GROUND" || p.state() == "LAND")
        assertEquals(floor - p.f("sh") / 2f, p.f("cy"), 1f)
        assertEquals(0f, p.f("ang"), 0.001f)
    }

    @Test fun shakingKeepsHerInsideTheScreen() {
        val p = pet()
        p.call("startPhysics", 0f, 0f, 0f)
        // Sacudidas fuertes de lado a lado y arriba y abajo durante 4 s.
        repeat(240) { i ->
            p.set("lx", if ((i / 6) % 2 == 0) 25f else -25f)
            p.set("ly", if ((i / 9) % 2 == 0) 20f else -20f)
            p.call("step", 1 / 60f); inside(p)
        }
    }

    @Test fun grabbedSheHangsFromTheFingerAndFliesWhenReleased() {
        val p = pet()
        val cx = p.f("cx"); val cy = p.f("cy")
        assertTrue("debería detectar el toque en su centro", p.hits(cx, cy))
        p.touch(MotionEvent.ACTION_DOWN, cx, cy - 20f)
        assertTrue(p.holding)
        // Subirla 500 px y esperar: el punto agarrado sigue al dedo y el cuerpo cuelga debajo.
        p.touch(MotionEvent.ACTION_MOVE, 360f, 500f)
        p.step(3f, ::inside)
        val ang = p.f("ang"); val ax = p.f("ax"); val ay = p.f("ay")
        val gx = p.f("cx") + ax * kotlin.math.cos(ang) - ay * kotlin.math.sin(ang)
        val gy = p.f("cy") + ax * kotlin.math.sin(ang) + ay * kotlin.math.cos(ang)
        assertTrue("el punto agarrado debería estar en el dedo: ${hypot(gx - 360f, gy - 500f)} px", hypot(gx - 360f, gy - 500f) < 25f)
        // Aventarla: mover rápido y soltar.
        repeat(6) { i -> p.touch(MotionEvent.ACTION_MOVE, 360f + i * 60f, 500f - i * 40f); p.call("step", 1 / 60f) }
        p.touch(MotionEvent.ACTION_UP, 660f, 260f)
        assertFalse(p.holding)
        assertTrue("debería salir volando", hypot(p.f("vx"), p.f("vy")) > 500f)
        assertTrue("con tope de velocidad", hypot(p.f("vx"), p.f("vy")) <= 3200f * p.f("k") + 1f)
        p.step(12f, ::inside)
        assertTrue(p.state() == "GROUND" || p.state() == "LAND")
    }

    @Test fun tiltingThePhoneMakesHerFallToThatSideAndSleep() {
        val p = pet()
        p.set("gx", 9.8f); p.set("gy", 0f) // teléfono acostado de lado: «abajo» es la derecha
        p.call("startPhysics", 0f, 0f, 0f)
        p.step(6f, ::inside)
        assertEquals("PHYS", p.state())
        assertTrue("debería estar recargada en la derecha: x=${p.f("cx")}", p.f("cx") > w - p.f("sh"))
        assertTrue("debería dormir (sin cuadros)", javaClass.let { p.javaClass.getDeclaredField("sleeping").apply { isAccessible = true }.getBoolean(p) })
    }

    @Test fun tapWhileStandingIsAHopNotAThrow() {
        val p = pet()
        val cx = p.f("cx"); val cy = p.f("cy")
        p.touch(MotionEvent.ACTION_DOWN, cx, cy)
        p.touch(MotionEvent.ACTION_UP, cx, cy)
        assertEquals("CROUCH", p.state())
        p.step(3f, ::inside)
        assertEquals("GROUND", p.state())
        assertEquals(cx, p.f("cx"), 1f)
    }
}
