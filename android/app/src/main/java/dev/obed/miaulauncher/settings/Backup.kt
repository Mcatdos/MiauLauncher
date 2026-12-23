package dev.obed.miaulauncher.settings

import android.app.Activity
import android.content.Intent
import dev.obed.miaulauncher.Core
import dev.obed.miaulauncher.LauncherActivity
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Respaldo completo en un .zip: configuración, escritorio y cajón (JSON del núcleo), preferencias,
 * íconos y fuentes propias, y el fondo del cristal.
 * No incluye el secreto del bloqueo (lock.json): su hash en un archivo suelto se podría atacar sin
 * límite de intentos, sobre todo un PIN o un patrón.
 */
object Backup {
    private const val MANIFEST = "miau-backup.json"
    private val SKIP = setOf("lock.json")

    fun export(act: Activity, out: OutputStream) {
        Core.flush()
        val files = act.filesDir
        val prefs = File(act.applicationInfo.dataDir, "shared_prefs")
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(JSONObject()
                .put("app", act.packageName)
                .put("version", act.packageManager.getPackageInfo(act.packageName, 0).versionName)
                .put("created", System.currentTimeMillis())
                .toString(2).toByteArray())
            zip.closeEntry()
            fun add(root: File, prefix: String) = root.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(root).invariantSeparatorsPath
                if (rel in SKIP || rel.endsWith(".tmp") || rel.endsWith(".corrupt")) return@forEach
                zip.putNextEntry(ZipEntry("$prefix/$rel"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            add(files, "files")
            if (prefs.isDirectory) add(prefs, "prefs")
        }
    }

    /**
     * Restaura un respaldo y reinicia MiauLauncher. Devuelve un error legible si el archivo no es
     * un respaldo válido; en ese caso no se toca nada.
     */
    fun import(act: Activity, input: InputStream): String? {
        val staging = File(act.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        var hasManifest = false
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                if (e.name == MANIFEST) { hasManifest = true; continue }
                val rel = safePath(e.name) ?: return "El respaldo contiene rutas no válidas"
                val f = File(staging, rel).apply { parentFile?.mkdirs() }
                f.outputStream().use { zip.copyTo(it) }
            }
        }
        if (!hasManifest || !File(staging, "files/config.json").isFile) {
            staging.deleteRecursively()
            return "Este archivo no es un respaldo de MiauLauncher"
        }
        // A partir de aquí no se guarda nada más: lo pendiente se escribe ya y luego se reemplaza.
        Core.flush()
        val files = act.filesDir
        val prefs = File(act.applicationInfo.dataDir, "shared_prefs")
        files.listFiles()?.filter { it.name !in SKIP }?.forEach { it.deleteRecursively() }
        File(staging, "files").copyRecursively(files, overwrite = true)
        File(staging, "prefs").takeIf { it.isDirectory }?.copyRecursively(prefs, overwrite = true)
        staging.deleteRecursively()
        restart(act)
        return null
    }

    /** Solo acepta files/… o prefs/… sin «..» ni rutas absolutas (evita escribir fuera de la app). */
    fun safePath(name: String): String? {
        val n = name.replace('\\', '/')
        if (n.startsWith("/") || n.split('/').any { it == ".." || it.isEmpty() }) return null
        if (!n.startsWith("files/") && !n.startsWith("prefs/")) return null
        return n
    }

    /** El núcleo y las preferencias se leen al arrancar: lo más seguro es reiniciar el proceso. */
    private fun restart(act: Activity) {
        val i = Intent(act, LauncherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        act.startActivity(i)
        act.finishAffinity()
        Runtime.getRuntime().exit(0)
    }
}
