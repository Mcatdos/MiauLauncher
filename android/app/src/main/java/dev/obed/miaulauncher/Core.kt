package dev.obed.miaulauncher

/** Puente con el núcleo Rust (libmiau_core.so). Ver core/src/jni_api.rs. */
object Core {
    init {
        System.loadLibrary("miau_core")
    }

    // Estado y vistas (JSON)
    @JvmStatic external fun init(dir: String): Boolean
    @JvmStatic external fun syncApps(json: String)
    @JvmStatic external fun homeJson(): String
    @JvmStatic external fun drawerJson(tab: Long): String
    @JvmStatic external fun hiddenJson(): String
    @JvmStatic external fun allJson(): String
    @JvmStatic external fun searchJson(query: String, limit: Int): String
    @JvmStatic external fun suggestedJson(limit: Int): String
    @JvmStatic external fun recentJson(limit: Int): String
    @JvmStatic external fun recordLaunch(key: String)
    /** Espera a que el guardado en segundo plano llegue al disco. */
    @JvmStatic external fun flush()
    @JvmStatic external fun isLocked(key: String): Boolean
    @JvmStatic external fun isPackageLocked(pkg: String): Boolean
    @JvmStatic external fun edit(json: String): String
    @JvmStatic external fun configJson(): String
    @JvmStatic external fun setConfig(json: String): String

    // Contraseña (Argon2id en Rust)
    @JvmStatic external fun hasPassword(): Boolean
    @JvmStatic external fun setPassword(current: String?, new: String): String
    @JvmStatic external fun verifyPassword(pw: String): String

    // Instalador
    @JvmStatic external fun inspectApk(path: String): String

    // Pager continuo (física en Rust)
    @JvmStatic external fun pagerConfigure(count: Int, wrap: Boolean, effect: Int, stiffness: Float, damping: Float)
    @JvmStatic external fun pagerDragBegin()
    @JvmStatic external fun pagerDragBy(deltaPages: Float)
    @JvmStatic external fun pagerRelease(velocityPagesPerSec: Float)
    @JvmStatic external fun pagerSnapTo(page: Int, animate: Boolean)
    @JvmStatic external fun pagerStep(dtSeconds: Float): Boolean
    @JvmStatic external fun pagerPosition(): Float
    @JvmStatic external fun pagerCurrentPage(): Int
    @JvmStatic external fun pagerTransforms(width: Float, height: Float, out: FloatArray)

    // Cajón superpuesto (resorte en Rust)
    @JvmStatic external fun sheetConfigure(stiffness: Float, damping: Float)
    @JvmStatic external fun sheetDragBegin()
    @JvmStatic external fun sheetDragBy(delta: Float)
    @JvmStatic external fun sheetRelease(velocity: Float)
    @JvmStatic external fun sheetSnap(open: Boolean, animate: Boolean)
    @JvmStatic external fun sheetStep(dtSeconds: Float): Boolean
    @JvmStatic external fun sheetPosition(): Float
    @JvmStatic external fun sheetIsOpen(): Boolean
    @JvmStatic external fun sheetTransform(style: Int, dir: Int, width: Float, height: Float, out: FloatArray)

    // Formas procedurales
    @JvmStatic external fun shapeOutline(size: Float, tl: Float, tr: Float, br: Float, bl: Float, exponent: Float, segs: Int, out: FloatArray): Int

    const val STRIDE = 9
    const val SHEET_STRIDE = 9
}
