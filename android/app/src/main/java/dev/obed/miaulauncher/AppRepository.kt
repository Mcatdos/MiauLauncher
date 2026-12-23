package dev.obed.miaulauncher

import android.app.ActivityOptions
import android.app.Application
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.LruCache
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Fuente de verdad de las apps instaladas (LauncherApps) y caché de íconos.
 * Todo lo pesado (consultar paquetes, cargar íconos) ocurre fuera del hilo principal
 * para que el escritorio nunca tartamudee.
 */
class AppRepository(private val app: Application) {
    private val la = app.getSystemService(LauncherApps::class.java)
    private val user: UserHandle = Process.myUserHandle()
    private val infos = ConcurrentHashMap<String, LauncherActivityInfo>()
    private val icons = LruCache<String, Drawable>(700)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val density = app.resources.displayMetrics.densityDpi

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: UserHandle) { dropIcons(p); refresh() }
        override fun onPackageAdded(p: String, u: UserHandle) = refresh()
        override fun onPackageChanged(p: String, u: UserHandle) { dropIcons(p); refresh() }
        override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = refresh()
        override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = refresh()
    }

    init {
        la.registerCallback(callback, main)
    }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    fun refresh() = io.execute {
        val list = la.getActivityList(null, user)
        val arr = JSONArray()
        val fresh = HashMap<String, LauncherActivityInfo>()
        for (i in list) {
            val key = i.componentName.flattenToString()
            fresh[key] = i
            arr.put(JSONObject()
                .put("key", key)
                .put("package", i.componentName.packageName)
                .put("label", i.label?.toString() ?: i.componentName.packageName)
                .put("install_time", i.firstInstallTime))
        }
        infos.keys.retainAll(fresh.keys)
        infos.putAll(fresh)
        Core.syncApps(arr.toString())
        notifyChanged()
        // Precarga de íconos en segundo plano: el cajón abre ya con todo listo.
        for ((k, i) in fresh) if (icons.get(k) == null) runCatching { icons.put(k, i.getIcon(density)) }
    }

    fun notifyChanged() = main.post { listeners.forEach { it() } }

    private fun dropIcons(pkg: String) {
        icons.snapshot().keys.filter { it.startsWith("$pkg/") }.forEach { icons.remove(it) }
        dev.obed.miaulauncher.ui.IconRenderer.forget("$pkg/")
    }

    fun icon(a: AppV): Drawable {
        val ck = a.iconPath?.let { "c:$it" } ?: a.key
        icons.get(ck)?.let { return it }
        val d = a.iconPath?.let { p -> BitmapFactory.decodeFile(p)?.let { BitmapDrawable(app.resources, it) } }
            ?: infos[a.key]?.getIcon(density)
            ?: app.packageManager.defaultActivityIcon
        icons.put(ck, d)
        return d
    }

    // ---------------- Biblioteca: clasificación ----------------

    private val catPrefs = app.getSharedPreferences("miau_categories", android.content.Context.MODE_PRIVATE)
    /** pkg → ¿trae motor de juegos? (leído del APK una sola vez por versión instalada). */
    private val engine = ConcurrentHashMap<String, Boolean>()
    @Volatile private var scanning = false

    /** Lo que se sabe para clasificar (sin tocar el disco: lo pesado lo hace [scanGames]). */
    fun catInfo(key: String): CatInfo? = infos[key]?.applicationInfo?.let { ai ->
        @Suppress("DEPRECATION")
        val flagGame = ai.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME != 0
        CatInfo(ai.category, ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0, flagGame || engine[ai.packageName] == true)
    }

    fun manualCategory(key: String): String? = catPrefs.getString("m:$key", null)
    fun setManualCategory(key: String, name: String?) {
        catPrefs.edit().apply { if (name == null) remove("m:$key") else putString("m:$key", name) }.apply()
    }

    /**
     * Busca motores de juego dentro de los APK (solo lee el índice del zip, no lo descomprime) en un hilo
     * de baja prioridad, y guarda el resultado por versión. Al terminar avisa a [done] en el hilo principal.
     */
    fun scanGames(done: () -> Unit) {
        if (scanning) return
        scanning = true
        Thread({
            var changed = false
            val seen = HashSet<String>()
            var complete = true
            // Un solo guardado al final: uno por app eran cientos de escrituras en la eMMC.
            val save = catPrefs.edit()
            for (i in infos.values.toList()) {
                val ai = i.applicationInfo ?: continue
                val pkg = ai.packageName
                if (engine.containsKey(pkg)) { complete = false; continue }
                val ver = runCatching { app.packageManager.getPackageInfo(pkg, 0).lastUpdateTime }.getOrDefault(0L)
                val k = "e:$pkg@$ver"
                seen += k
                val known = if (catPrefs.contains(k)) catPrefs.getBoolean(k, false) else null
                val isGame = known ?: (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 && hasEngine(ai)).also {
                    save.putBoolean(k, it)
                }
                engine[pkg] = isGame
                if (isGame) changed = true
            }
            if (complete) catPrefs.all.keys.filter { it.startsWith("e:") && it !in seen }.forEach { save.remove(it) } // versiones viejas
            save.apply()
            scanning = false
            if (changed) main.post(done)
        }, "miau-cats").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    private fun hasEngine(ai: android.content.pm.ApplicationInfo): Boolean {
        val files = listOfNotNull(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())
        for (f in files) {
            val hit = runCatching {
                java.util.zip.ZipFile(f).use { z ->
                    val e = z.entries()
                    var found = false
                    while (e.hasMoreElements() && !found) {
                        val n = e.nextElement().name
                        found = AppCategories.ENGINE_MARKERS.any { n.contains(it) }
                    }
                    found
                }
            }.getOrDefault(false)
            if (hit) return true
        }
        return false
    }

    fun originalIcon(key: String): Drawable? = infos[key]?.getIcon(density)

    /** Opciones de animación al abrir una app según la configuración. */
    fun launchOptions(from: View?): android.os.Bundle? {
        val anim = dev.obed.miaulauncher.ui.Style.cfg.appOpenAnim
        return when (anim) {
            "system" -> null
            "zoom" -> from?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
            "reveal" -> from?.let { ActivityOptions.makeClipRevealAnimation(it, 0, 0, it.width, it.height).toBundle() }
            "slide_up" -> ActivityOptions.makeCustomAnimation(app, R.anim.open_slide_up, R.anim.launcher_exit).toBundle()
            "fade" -> ActivityOptions.makeCustomAnimation(app, R.anim.open_fade, R.anim.launcher_exit).toBundle()
            "pop" -> ActivityOptions.makeCustomAnimation(app, R.anim.open_pop, R.anim.launcher_exit).toBundle()
            "none" -> ActivityOptions.makeCustomAnimation(app, R.anim.none, R.anim.none).toBundle()
            else -> null
        }
    }

    fun launch(a: AppV, from: View?, options: android.os.Bundle? = launchOptions(from)) {
        val cn = a.component ?: return
        val bounds = from?.let { Rect().also { r -> it.getGlobalVisibleRect(r) } }
        try {
            la.startMainActivity(cn, user, bounds, options)
            Core.recordLaunch(a.key)
        } catch (e: Exception) {
            app.toast("No se pudo abrir ${a.label}")
        }
    }

    fun appInfo(a: AppV) {
        a.component?.let { runCatching { la.startAppDetailsActivity(it, user, null, null) } }
    }

    /** Accesos directos de la app (como en Nova). Requiere ser el launcher predeterminado. */
    fun shortcuts(pkg: String): List<ShortcutInfo> = try {
        if (!la.hasShortcutHostPermission()) emptyList()
        else la.getShortcuts(LauncherApps.ShortcutQuery().setPackage(pkg).setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED), user)
            ?.sortedBy { it.rank }?.take(5) ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    fun shortcutIcon(s: ShortcutInfo): Drawable? = runCatching { la.getShortcutIconDrawable(s, density) }.getOrNull()

    fun startShortcut(s: ShortcutInfo, from: View?) {
        val bounds = from?.let { Rect().also { r -> it.getGlobalVisibleRect(r) } }
        runCatching { la.startShortcut(s, bounds, launchOptions(from)) }.onFailure { app.toast("No se pudo abrir el acceso") }
    }

    /** Todas las apps visibles (para elegir apps de cajones, grupos, dock…). */
    fun allApps(): List<AppV> = JSONArray(Core.allJson()).map(AppV::from)
}
