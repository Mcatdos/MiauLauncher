package dev.obed.miaulauncher

import android.app.AlertDialog
import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.roundToInt

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density).roundToInt()
val Float.dp: Float get() = this * Resources.getSystem().displayMetrics.density
val Float.sp: Float get() = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, this, Resources.getSystem().displayMetrics)

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun Context.dialog(): AlertDialog.Builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

fun View.haptic() {
    if (dev.obed.miaulauncher.ui.Style.cfg.haptics) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

fun rounded(color: Int, radiusDp: Float = 18f) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radiusDp.dp
}

fun withAlpha(color: Int, alpha: Float) = Color.argb((alpha * 255).roundToInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

/** Nombre visible de un archivo elegido por el usuario (null si el proveedor no lo da o falla). */
fun Context.displayName(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()

/** Diálogo con un campo de texto. */
fun Context.prompt(title: String, initial: String = "", hint: String = "", password: Boolean = false, onOk: (String) -> Unit) {
    val input = EditText(this).apply {
        setText(initial)
        setHint(hint)
        setSingleLine()
        if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setSelection(text.length)
    }
    val box = FrameLayout(this).apply { setPadding(24.dp, 8.dp, 24.dp, 0); addView(input) }
    dialog().setTitle(title).setView(box)
        .setPositiveButton("Aceptar") { _, _ -> onOk(input.text.toString()) }
        .setNegativeButton("Cancelar", null)
        .show()
    input.requestFocus()
}

/** Elegir varias apps con casillas. */
fun Context.chooseApps(title: String, all: List<AppV>, selected: Set<String>, onOk: (List<String>) -> Unit) {
    val checked = BooleanArray(all.size) { all[it].key in selected }
    dialog().setTitle(title)
        .setMultiChoiceItems(all.map { it.label }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
        .setPositiveButton("Aceptar") { _, _ -> onOk(all.filterIndexed { i, _ -> checked[i] }.map { it.key }) }
        .setNegativeButton("Cancelar", null)
        .show()
}

fun Context.choose(title: String, options: List<String>, onPick: (Int) -> Unit) {
    dialog().setTitle(title).setItems(options.toTypedArray()) { _, i -> onPick(i) }.show()
}

val PALETTE = listOf(
    0xFFFF8A3D.toInt(), 0xFFE8431F.toInt(), 0xFFFF4F8B.toInt(), 0xFFB45CFF.toInt(), 0xFF5B7CFF.toInt(),
    0xFF1FB6FF.toInt(), 0xFF19C59A.toInt(), 0xFF8BD13A.toInt(), 0xFFFFC93C.toInt(), 0xFF9E9E9E.toInt(),
)
val PALETTE_NAMES = listOf("Naranja", "Rojo", "Rosa", "Morado", "Azul", "Celeste", "Verde agua", "Verde", "Amarillo", "Gris")
