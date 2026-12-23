package dev.obed.miaulauncher.lock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import dev.obed.miaulauncher.Core

/**
 * Bloqueo reforzado (opcional): si una app bloqueada pasa a primer plano por cualquier vía
 * (notificación, recientes, otra app), se muestra LockActivity encima.
 * Solo escucha cambios de ventana; no lee contenido de pantalla.
 */
class MiauAccessibility : AccessibilityService() {
    private var lastPkg: String? = null

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        // El teclado, la barra de notificaciones, diálogos de permisos o de Google, etc. abren ventanas
        // propias encima de la app: no cuentan como salir de ella.
        if (pkg == lastPkg || !isRealApp(pkg)) return
        lastPkg?.let { AppLock.left(it) }
        lastPkg = pkg
        if (pkg == packageName) return
        if (Core.isPackageLocked(pkg) && !AppLock.isUnlocked(pkg)) {
            startActivity(Intent(this, LockActivity::class.java)
                .putExtra(LockActivity.EXTRA_PKG, pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        }
    }

    private val realApp = HashMap<String, Boolean>()

    /** Una app con ícono en el launcher (o el propio launcher), que no sea un teclado ni la UI del sistema. */
    private fun isRealApp(pkg: String): Boolean = realApp.getOrPut(pkg) {
        if (pkg == packageName) return@getOrPut true
        if (pkg == "com.android.systemui" || pkg == "android") return@getOrPut false
        val ime = getSystemService(InputMethodManager::class.java)?.inputMethodList?.any { it.packageName == pkg } == true
        !ime && packageManager.getLaunchIntentForPackage(pkg) != null
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: MiauAccessibility? = null
        fun lockScreen() = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
        fun notifications() = instance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true
    }
}
