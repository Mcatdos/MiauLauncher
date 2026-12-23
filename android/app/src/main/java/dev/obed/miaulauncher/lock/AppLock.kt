package dev.obed.miaulauncher.lock

import android.app.Activity
import android.app.AlertDialog
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.obed.miaulauncher.Cfg
import dev.obed.miaulauncher.Core
import dev.obed.miaulauncher.dialog
import dev.obed.miaulauncher.dp
import dev.obed.miaulauncher.toast
import org.json.JSONObject

/**
 * Bloqueo de apps con huella (BiometricPrompt) y contraseña, PIN o patrón propios (hash Argon2id en Rust).
 * Tras desbloquear, la app queda abierta mientras la uses; al salir, unos segundos más (configurable)
 * o hasta apagar la pantalla.
 */
object AppLock {
    private val unlocked = HashMap<String, Long>()
    private const val OPEN = Long.MAX_VALUE

    val KINDS = listOf("password" to "Contraseña", "pin" to "PIN", "pattern" to "Patrón")
    fun kind() = Cfg.load().lockType
    fun kindName(k: String = kind()) = KINDS.firstOrNull { it.first == k }?.second ?: "Contraseña"
    private fun fem(k: String) = k == "password"
    private fun lower(k: String) = kindName(k).let { if (k == "pin") it else it.lowercase() }
    private fun wrong(k: String = kind()) = kindName(k) + if (fem(k)) " incorrecta" else " incorrecto"

    fun isUnlocked(pkg: String) = (unlocked[pkg] ?: 0L) > SystemClock.elapsedRealtime()

    /** Desbloqueada mientras siga en primer plano; el tiempo de gracia empieza al salir ([left]). */
    fun markUnlocked(pkg: String) { unlocked[pkg] = OPEN }

    /** El usuario salió de [pkg]: sigue abierta solo los segundos de gracia. */
    fun left(pkg: String) {
        if (unlocked[pkg] == OPEN) unlocked[pkg] = SystemClock.elapsedRealtime() + Cfg.load().lockGrace.coerceAtLeast(5) * 1000L
    }

    /** Volvió al launcher: todas las apps abiertas empiezan su tiempo de gracia. */
    fun leftAll() = unlocked.keys.toList().forEach { left(it) }

    fun reset() = unlocked.clear()

    fun canLock(act: FragmentActivity) = Core.hasPassword() || biometricReady(act)

    fun biometricReady(act: FragmentActivity) =
        BiometricManager.from(act).canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

    /** Ejecuta [onOk] si la app no está bloqueada o si el usuario se autentica. */
    fun require(act: FragmentActivity, pkg: String, title: String, onOk: () -> Unit) {
        if (isUnlocked(pkg)) return onOk()
        prompt(act, title, onOk = { markUnlocked(pkg); onOk() }, onCancel = {})
    }

    fun prompt(act: FragmentActivity, title: String, onOk: () -> Unit, onCancel: () -> Unit) {
        val bio = biometricReady(act)
        when {
            bio && (Cfg.load().preferBiometric || !Core.hasPassword()) -> biometric(act, title, onOk, onCancel)
            Core.hasPassword() -> secret(act, title, onOk, onCancel)
            bio -> biometric(act, title, onOk, onCancel)
            else -> onOk() // sin métodos configurados no se puede bloquear
        }
    }

    private fun biometric(act: FragmentActivity, title: String, onOk: () -> Unit, onCancel: () -> Unit) {
        val hasPw = Core.hasPassword()
        val prompt = BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
            override fun onAuthenticationError(code: Int, msg: CharSequence) {
                if (code == BiometricPrompt.ERROR_NEGATIVE_BUTTON && hasPw) secret(act, title, onOk, onCancel)
                else onCancel()
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Pon tu dedo en el sensor")
                .setNegativeButtonText(if (hasPw) "Usar ${lower(kind())}" else "Cancelar")
                .setAllowedAuthenticators(BIOMETRIC_WEAK)
                .setConfirmationRequired(false)
                .build(),
        )
    }

    /** Pide el secreto (contraseña, PIN o patrón) y lo verifica en el núcleo. */
    fun secret(act: Activity, title: String, onOk: () -> Unit, onCancel: () -> Unit) {
        ask(act, title, kind(), onCancel = onCancel) { value, retry ->
            val r = JSONObject(Core.verifyPassword(value))
            when {
                r.optBoolean("ok") -> { onOk(); true }
                r.optLong("retry_after_ms") > 0 -> { act.toast("Demasiados intentos. Espera ${r.optLong("retry_after_ms") / 1000} s"); onCancel(); true }
                else -> { act.toast("${wrong()} (${r.optInt("attempts_left")} intentos)"); retry(); false }
            }
        }
    }

    /**
     * Cambia el método y el secreto: verifica el actual (si hay) y pide el nuevo dos veces.
     * [onDone] recibe true si se guardó.
     */
    fun change(act: Activity, newKind: String, onDone: (Boolean) -> Unit = {}) {
        fun askNew(cur: String?) {
            val min = if (newKind == "pattern") "une al menos 4 puntos" else "mín. 4"
            ask(act, "${if (fem(newKind)) "Nueva" else "Nuevo"} ${lower(newKind)} ($min)", newKind, onCancel = { onDone(false) }) { first, _ ->
                ask(act, "Repítelo para confirmar", newKind, onCancel = { onDone(false) }) { second, retry ->
                    if (second != first) { act.toast("No coincide, inténtalo de nuevo"); retry(); return@ask false }
                    val r = JSONObject(Core.setPassword(cur, first))
                    if (r.optBoolean("ok")) {
                        val cfg = Cfg.load(); cfg.o.put("lock_type", newKind); cfg.save()
                        act.toast(kindName(newKind) + if (fem(newKind)) " guardada" else " guardado")
                    } else act.toast(r.optString("error"))
                    onDone(r.optBoolean("ok"))
                    true
                }
                true
            }
        }
        if (!Core.hasPassword()) return askNew(null)
        ask(act, "${kindName()} actual", kind(), onCancel = { onDone(false) }) { cur, retry ->
            if (JSONObject(Core.verifyPassword(cur)).optBoolean("ok")) { askNew(cur); true }
            else { act.toast(wrong()); retry(); false }
        }
    }

    /**
     * Diálogo para escribir un secreto del tipo [kind]. [onValue] devuelve true para cerrar;
     * si devuelve false, llama antes a retry() para limpiar la entrada y seguir.
     */
    private fun ask(act: Activity, title: String, kind: String, onCancel: () -> Unit, onValue: (String, retry: () -> Unit) -> Boolean) {
        var done = false
        lateinit var dlg: AlertDialog
        val box = FrameLayout(act).apply { setPadding(24.dp, 8.dp, 24.dp, 8.dp) }
        if (kind == "pattern") {
            lateinit var pv: PatternView
            pv = PatternView(act) { v ->
                if (v.length < 4) { pv.reject(); act.toast("Une al menos 4 puntos"); return@PatternView }
                if (onValue(v) { pv.reject() }) { done = true; dlg.dismiss() }
            }
            box.addView(pv, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
            dlg = act.dialog().setTitle(title).setView(box).setNegativeButton("Cancelar", null).create()
        } else {
            val input = EditText(act).apply {
                hint = if (kind == "pin") "PIN" else "Contraseña"
                inputType = if (kind == "pin") InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                if (kind == "pin") { gravity = Gravity.CENTER; textSize = 26f; letterSpacing = 0.3f }
                setSingleLine()
            }
            box.addView(input)
            val submit = {
                if (onValue(input.text.toString()) { input.text.clear() }) { done = true; dlg.dismiss() }
            }
            input.setOnEditorActionListener { _, _, _ -> submit(); true }
            dlg = act.dialog().setTitle(title).setView(box)
                .setPositiveButton("Aceptar", null).setNegativeButton("Cancelar", null).create()
            dlg.setOnShowListener {
                // Botón manual: el diálogo no se cierra solo si el secreto es incorrecto.
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
                input.requestFocus()
                dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            }
        }
        dlg.setOnDismissListener { if (!done) onCancel() }
        dlg.show()
    }
}
