package dev.obed.miaulauncher.apk

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.obed.miaulauncher.toast
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipFile

/** Instala APK sueltos o paquetes con splits (.apks/.xapk) con una sesión de PackageInstaller. */
object Installer {
    const val ACTION = "dev.obed.miaulauncher.INSTALL_STATUS"

    /** Quien muestra el progreso (el gestor de APKs); recibe el resultado final del sistema. */
    @Volatile var onStatus: ((status: Int, message: String, extras: String) -> Unit)? = null

    /**
     * Copia el paquete a la sesión y la confirma. [log] recibe cada paso; [progress] va de 0 a 1
     * mientras se copia. Devuelve el id de la sesión.
     */
    fun install(ctx: Context, file: File, info: JSONObject, log: (String) -> Unit, progress: (Float) -> Unit): Int {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(info.optString("package"))
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        log("Sesión de instalación #$id creada")
        pi.openSession(id).use { s ->
            var lastPct = -1
            // Avisa solo cuando cambia el porcentaje (cada aviso al sistema es una llamada entre procesos).
            fun report(f: Float) { val pct = (f * 100).toInt(); if (pct != lastPct) { lastPct = pct; s.setStagingProgress(f); progress(f) } }
            if (info.optString("kind") == "bundle") {
                val splits = info.optJSONArray("splits")
                ZipFile(file).use { z ->
                    val entries = (0 until (splits?.length() ?: 0)).mapNotNull { i ->
                        val name = splits!!.getString(i)
                        z.getEntry(name).also { if (it == null) log("⚠ No está en el paquete: $name") }
                    }
                    val total = entries.sumOf { it.size }.coerceAtLeast(1L)
                    var done = 0L
                    for (e in entries) {
                        log("Copiando ${e.name} (${e.size / 1024} KB)")
                        s.openWrite(e.name.substringAfterLast('/'), 0, e.size).use { out ->
                            z.getInputStream(e).use { copy(it, out) { n -> done += n; report(done.toFloat() / total) } }
                            s.fsync(out)
                        }
                    }
                }
            } else {
                val total = file.length().coerceAtLeast(1L)
                var done = 0L
                log("Copiando base.apk (${total / 1024} KB)")
                s.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { copy(it, out) { n -> done += n; report(done.toFloat() / total) } }
                    s.fsync(out)
                }
            }
            val intent = Intent(ctx, InstallReceiver::class.java).setAction(ACTION)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            log("Enviando a Android para instalar…")
            s.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
        return id
    }

    private fun copy(i: InputStream, o: OutputStream, onChunk: (Int) -> Unit) {
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            o.write(buf, 0, n)
            onChunk(n)
        }
    }

    /** Explicación en español de los códigos de PackageInstaller. */
    fun explain(status: Int): String = when (status) {
        PackageInstaller.STATUS_SUCCESS -> "Instalada correctamente"
        PackageInstaller.STATUS_FAILURE_ABORTED -> "Instalación cancelada"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Bloqueada por el sistema o por Play Protect"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Conflicto con la app ya instalada: suele ser una firma distinta. Desinstala la versión actual y vuelve a intentarlo"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Incompatible con este teléfono (versión de Android o arquitectura del procesador)"
        PackageInstaller.STATUS_FAILURE_INVALID -> "El paquete está dañado o incompleto"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "No hay espacio suficiente"
        PackageInstaller.STATUS_PENDING_USER_ACTION -> "Android pide tu confirmación"
        else -> "Falló la instalación (código $status)"
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { ctx.startActivity(it) }
        }
        val extras = intent.extras?.keySet()?.filter { it != Intent.EXTRA_INTENT }
            ?.joinToString("\n") { k -> "  $k = ${@Suppress("DEPRECATION") intent.extras?.get(k)}" }.orEmpty()
        val l = Installer.onStatus
        if (l != null) Handler(Looper.getMainLooper()).post { l(status, msg, extras) }
        else when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> Unit
            PackageInstaller.STATUS_SUCCESS -> ctx.toast("Instalación completada ✓")
            else -> ctx.toast("No se instaló: ${Installer.explain(status)}")
        }
    }
}
