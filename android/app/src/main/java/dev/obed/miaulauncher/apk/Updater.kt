package dev.obed.miaulauncher.apk

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import dev.obed.miaulauncher.BuildConfig
import dev.obed.miaulauncher.dialog
import dev.obed.miaulauncher.toast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Auto-actualización como la de Miautify: compara release/version.txt del repo (API de contenidos de
 * GitHub) con la versión instalada y, si es mayor, baja release/MiauLauncher.apk y lo instala.
 * Android solo acepta el APK si está firmado con la misma clave que el instalado.
 * El token (solo hace falta si el repo es privado) vive en noBackupFilesDir: no entra en el
 * respaldo exportable ni en la copia de seguridad de Google.
 */
object Updater {
    const val DEFAULT_REPO = "mcatdos/MiauLauncher"
    private const val VERSION_FILE = "release/version.txt"
    private const val APK_FILE = "release/MiauLauncher.apk"
    private const val MAX_APK = 60L * 1024 * 1024
    private const val AUTO_EVERY_MS = 12 * 3600 * 1000L

    data class Config(val repo: String, val token: String)

    // ---------------- Configuración ----------------

    private fun ini(ctx: Context) = File(ctx.noBackupFilesDir, "update.ini")

    fun parseIni(s: String): Config {
        val kv = s.lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        return Config(kv["repo"].orEmpty().ifEmpty { DEFAULT_REPO }, kv["token"].orEmpty())
    }

    fun load(ctx: Context) = parseIni(runCatching { ini(ctx).readText() }.getOrDefault(""))

    fun save(ctx: Context, c: Config) = ini(ctx).writeText("repo=${c.repo.trim()}\ntoken=${c.token.trim()}\n")

    fun validRepo(r: String) = Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+").matches(r.trim())

    // ---------------- Versión y descarga ----------------

    private fun parts(v: String) = v.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }

    fun isNewer(remote: String, local: String): Boolean {
        val r = parts(remote); val l = parts(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val d = r.getOrElse(i) { 0 } - l.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun open(c: Config, file: String): HttpURLConnection {
        val con = URL("https://api.github.com/repos/${c.repo}/contents/$file?ref=main").openConnection() as HttpURLConnection
        con.connectTimeout = 15_000; con.readTimeout = 30_000
        con.setRequestProperty("Accept", "application/vnd.github.raw")
        con.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        con.setRequestProperty("User-Agent", "MiauLauncher")
        if (c.token.isNotEmpty()) con.setRequestProperty("Authorization", "Bearer ${c.token}")
        when (val code = con.responseCode) {
            200 -> return con
            401 -> throw IOException("El token no es válido o caducó")
            404 -> throw IOException(if (c.token.isEmpty()) "No se encontró ${c.repo}. Si es privado, pon tu token" else "No se encontró la versión publicada (¿el token tiene acceso a ${c.repo}?)")
            403, 429 -> throw IOException("GitHub rechazó la petición (límite de consultas o permisos del token)")
            else -> throw IOException("GitHub respondió $code")
        }
    }

    private fun remoteVersion(c: Config): String {
        val con = open(c, VERSION_FILE)
        try {
            val v = con.inputStream.bufferedReader().readLine().orEmpty().trim()
            if (!Regex("v?\\d+(\\.\\d+)*").matches(v)) throw IOException("version.txt no es válido")
            return v
        } finally { con.disconnect() }
    }

    private fun download(ctx: Context, c: Config, progress: (Int) -> Unit): File {
        val out = File(File(ctx.cacheDir, "update").apply { deleteRecursively(); mkdirs() }, "MiauLauncher.apk")
        val con = open(c, APK_FILE)
        try {
            val total = con.contentLengthLong
            var done = 0L; var last = -1
            con.inputStream.use { i -> out.outputStream().use { o ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > MAX_APK) throw IOException("El archivo publicado es demasiado grande")
                    o.write(buf, 0, n)
                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                    if (pct != last) { last = pct; progress(pct) }
                }
            } }
            if (total > 0 && done != total) throw IOException("La descarga quedó incompleta")
        } finally { con.disconnect() }
        val pkg = ctx.packageManager.getPackageArchiveInfo(out.absolutePath, 0)?.packageName
        if (pkg != ctx.packageName) throw IOException("Lo descargado no es un APK de MiauLauncher")
        return out
    }

    // ---------------- Interfaz ----------------

    private var lastAuto = 0L
    private var busy = false

    /** Al volver al escritorio: busca como mucho cada 12 h y solo avisa si hay versión nueva. */
    fun autoCheck(act: Activity) {
        val now = SystemClock.elapsedRealtime()
        if (lastAuto != 0L && now - lastAuto < AUTO_EVERY_MS) return
        lastAuto = now
        check(act, silent = true)
    }

    fun check(act: Activity, silent: Boolean = false) {
        if (busy) { if (!silent) act.toast("Ya se está buscando o descargando"); return }
        busy = true
        if (!silent) act.toast("Buscando actualizaciones…")
        val c = load(act)
        thread(name = "update") {
            val r = runCatching { remoteVersion(c) }
            act.runOnUiThread {
                busy = false
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                val v = r.getOrNull()
                when {
                    v != null && isNewer(v, BuildConfig.VERSION_NAME) -> offer(act, c, v)
                    silent -> Unit
                    v != null -> info(act, "Estás al día", "Tienes la ${BuildConfig.VERSION_NAME} y la publicada es la $v.")
                    else -> info(act, "No se pudo buscar", reason(r.exceptionOrNull()))
                }
            }
        }
    }

    private fun reason(e: Throwable?) = when (e) {
        is java.net.UnknownHostException, is java.net.SocketTimeoutException -> "Sin conexión con GitHub. Revisa tu internet."
        else -> e?.message ?: "Error desconocido"
    }

    private fun info(act: Activity, title: String, msg: String) {
        act.dialog().setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun offer(act: Activity, c: Config, v: String) {
        act.dialog().setTitle("MiauLauncher $v disponible")
            .setMessage("Tienes la ${BuildConfig.VERSION_NAME}. Se instala encima y conservas tu escritorio y ajustes. El launcher se cierra un momento al terminar.")
            .setPositiveButton("Actualizar") { _, _ -> install(act, c) }
            .setNegativeButton("Ahora no", null).show()
    }

    private fun install(act: Activity, c: Config) {
        if (!act.packageManager.canRequestPackageInstalls()) {
            act.toast("Permite que MiauLauncher instale apps y vuelve a intentarlo")
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
            return
        }
        if (busy) return
        busy = true
        val dlg = act.dialog().setTitle("Actualizando").setMessage("Descargando…").setCancelable(false).show()
        val app = act.applicationContext
        thread(name = "update") {
            val r = runCatching {
                val apk = download(app, c) { pct -> act.runOnUiThread { dlg.setMessage("Descargando… $pct %") } }
                act.runOnUiThread { dlg.setMessage("Instalando…") }
                // El resultado llega a InstallReceiver, que pide la confirmación de Android o avisa del error.
                Installer.install(app, apk, JSONObject().put("package", app.packageName), {}, {})
            }
            act.runOnUiThread {
                busy = false
                if (act.isDestroyed) return@runOnUiThread
                dlg.dismiss()
                r.exceptionOrNull()?.let { info(act, "No se pudo actualizar", reason(it)) }
            }
        }
    }
}
