package dev.obed.miaulauncher

import android.graphics.RectF
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import dev.obed.miaulauncher.ui.AppIconView
import dev.obed.miaulauncher.ui.CellLayout
import dev.obed.miaulauncher.ui.ContinuousPager
import dev.obed.miaulauncher.ui.DrawerPage
import dev.obed.miaulauncher.ui.Glass
import dev.obed.miaulauncher.ui.GlassFrame
import dev.obed.miaulauncher.ui.Jiggle
import dev.obed.miaulauncher.ui.LaunchOverlay
import dev.obed.miaulauncher.ui.Motion
import dev.obed.miaulauncher.ui.PageIndicator
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock
import java.lang.ref.WeakReference
import java.time.Duration

/**
 * Abre el escritorio completo y comprueba fugas y estados visuales que ya fallaron alguna vez.
 * Usa el núcleo Rust compilado para la PC: `cargo build --release` en core/ y
 * `-Djava.library.path=…/core/target/release` en la JVM de pruebas. Sin él, se omiten.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherAuditTest {
    @Before fun frames() { ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16)) }
    @Before fun core() = Assume.assumeTrue(System.getProperty("java.library.path").orEmpty().split(':').any { java.io.File(it, "libmiau_core.so").exists() })

    /** Avanza el reloj cuadro a cuadro con un tope de tareas (una animación continua no debe colgar la prueba). */
    private fun idle(ms: Long = 1500) = repeat((ms / 16).toInt()) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(16))
        val l = shadowOf(Looper.getMainLooper())
        var n = 0
        while (n++ < 60 && !l.isIdle) l.runOneTask()
    }
    private fun Any.field(n: String): Any? = javaClass.getDeclaredField(n).apply { isAccessible = true }.get(this)
    private fun Any.call(n: String, vararg a: Any?): Any? = javaClass.declaredMethods.first { it.name == n && it.parameterCount == a.size }.apply { isAccessible = true }.invoke(this, *a)

    private fun launch(style: JSONObject.() -> Unit = {}): ActivityController<LauncherActivity> {
        Core.syncApps("""[${(1..12).joinToString { """{"key":"com.app$it/.Main","package":"com.app$it","label":"App $it","install_time":$it}""" }}]""")
        // Sin el aviso «¿Usar como inicio?»: Robolectric guarda los diálogos mostrados y retendría la Activity.
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("miau", 0).edit().putBoolean("asked_default", true).commit()
        val cfg = Cfg.load(); LookPreset.apply(cfg.o); cfg.o.put("pet_enabled", false); cfg.o.style(); cfg.save()
        val c = Robolectric.buildActivity(LauncherActivity::class.java).setup()
        for (i in 1..6) Edits.run(Edits.addApp("com.app$i/.Main", 0))
        c.get().call("reload"); idle()
        return c
    }

    private fun gone(ref: WeakReference<*>): Boolean {
        repeat(20) { System.gc(); System.runFinalization(); idle(64); if (ref.get() == null) return true; Thread.sleep(50) }
        return false
    }

    /** Deja terminar las animaciones: AnimationHandler es compartido y una a medias congelaría las de la prueba siguiente. */
    private fun close(c: ActivityController<*>) { c.pause().stop().destroy(); idle(3000) }

    /** Usa y destruye un escritorio; devuelve solo una referencia débil. */
    private fun useAndDestroy(): WeakReference<LauncherActivity> {
        val c = launch(); val a = c.get()
        a.call("enterEdit"); idle(); a.call("exitEdit"); idle()
        (a.field("library")!!).let { it.call("enterList", false); idle(); it.call("back"); idle() }
        a.call("enterEdit"); idle(200) // se destruye en modo edición
        close(c)
        return WeakReference(a)
    }

    @Test fun animationEndListenersAreReleased() {
        val c = launch(); val v = View(c.get())
        val pending = Motion.field("endListeners") as Map<*, *>
        (c.get().field("root") as FrameLayout).addView(v)
        Motion.fade(v, 0f) { v.visibility = View.GONE }
        idle()
        assertEquals("quedan avisos de animaciones ya terminadas", 0, pending.size)
        close(c)
    }

    @Test fun jiggleStopsWithTheActivity() {
        useAndDestroy()
        assertFalse("el modo edición sigue activo sin escritorio", Jiggle.active)
        assertFalse("el reloj de la animación sigue corriendo", Jiggle.field("running") as Boolean)
    }

    @Test fun jiggleSleepsInBackground() {
        val c = launch(); c.get().call("enterEdit"); idle()
        c.pause().stop(); idle(300)
        assertFalse("anima 60 veces por segundo sin verse", Jiggle.field("running") as Boolean)
        c.start().resume(); idle(300)
        assertTrue("al volver debe seguir temblando", Jiggle.field("running") as Boolean)
        close(c)
    }

    @Test fun reloadsDoNotAccumulateGlass() {
        val c = launch { LookPreset.applyClassic(this); put("classic_glass", true) }
        val l = Glass.field("listeners") as List<*>
        c.get().call("reload"); idle(200)
        val before = l.size
        repeat(10) { c.get().call("reload"); idle(64) }
        assertEquals("cada recarga deja un cristal colgado", before, l.size)
        close(c)
    }

    @Test fun classicPagerDrawerShowsGlass() {
        val c = launch { LookPreset.applyClassic(this); put("classic_glass", true); put("drawer_mode", "pager") }
        val d = c.get().field("drawer") as DrawerPage
        assertTrue("fondo: ${d.background?.javaClass?.simpleName}", d.background is dev.obed.miaulauncher.ui.GlassDrawable)
        close(c)
    }

    @Test fun dockComesBackWhenLeavingLibraryToClassic() {
        val c = launch(); val a = c.get()
        (a.field("pager") as ContinuousPager).snapTo((a.field("pages") as List<*>).size, false); idle(200)
        val dock = a.field("dockGlass") as GlassFrame
        assertEquals("en la Biblioteca el dock se oculta", 0f, dock.alpha, 0.01f)
        a.call("switchStyle", true); idle()
        assertEquals("el dock quedó invisible en Clásico", 1f, dock.alpha, 0.01f)
        assertEquals(0f, dock.translationY, 0.5f)
        close(c)
    }

    @Test fun reloadDoesNotCutAPageAnimation() {
        val c = launch(); val a = c.get()
        Edits.run(Edits.addPage(1)); a.call("reload"); idle()
        val p = a.field("pager") as ContinuousPager
        p.snapTo(0, false); p.snapTo(1); idle(48)
        a.call("reload"); idle()
        assertEquals("la recarga canceló el cambio de página", 1, p.currentPage)
        Edits.run(Edits.removePage(1)); close(c)
    }

    @Test fun indicatorDoesNotBlinkWhenWrapping() {
        val c = launch()
        val i = PageIndicator(c.get())
        i.javaClass.methods.firstOrNull { it.name == "setWrap" }?.invoke(i, true)
        i.count = 3; i.stripCount = 4
        i.position = 0f; val at0 = i.alpha
        i.position = 3.98f
        assertEquals("la píldora se apaga de golpe al ir hacia atrás desde la primera página", at0, i.alpha, 0.05f)
        close(c)
    }

    @Test fun destroyedActivityIsCollected() {
        assertTrue("el escritorio destruido sigue en memoria", gone(useAndDestroy()))
    }

    @Test fun returningTwiceStillLandsOnTheIcon() {
        val c = launch(); val a = c.get()
        val fx = a.field("launchFx") as LaunchOverlay
        val page = (a.field("pages") as List<*>)[0] as CellLayout
        val icon = (0 until page.childCount).map(page::getChildAt).first { it is AppIconView }
        icon.performClick(); idle(1000)
        a.call("returnFromApp"); idle(48); a.call("returnFromApp")
        val from = fx.field("from") as RectF; val real = LaunchOverlay.rectOf(icon, a.field("root") as View)
        idle(3000)
        val rest = LaunchOverlay.rectOf(icon, a.field("root") as View)
        assertEquals("la tarjeta cayó lejos de su ícono", rest.centerX(), from.centerX(), 1.5f)
        assertEquals(rest.centerY(), from.centerY(), 1.5f)
        assertTrue("durante el regreso el escritorio aún está alejado", real.centerY() != rest.centerY())
        assertFalse(fx.covering)
        close(c)
    }
}
