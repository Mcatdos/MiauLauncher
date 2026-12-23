package dev.obed.miaulauncher.home

import androidx.activity.ComponentActivity
import dev.obed.miaulauncher.MiauApp

/** Dispositivo de Google Home listo para pintar. level = 0..100 si es atenuable. */
data class HomeDeviceUi(
    val id: String,
    val name: String,
    val room: String,
    val on: Boolean?,
    val level: Int?,
    val kind: String, // "light", "plug", "switch", "sensor", "thermostat", "other"
    val online: Boolean,
    val reading: String? = null, // p. ej. "22.5 °C" o "Abierto"
)

/**
 * Puente con el ecosistema Google Home. La implementación real (src/homeSdk) usa las
 * Google Home APIs; la de respaldo (src/homeStub) se usa si compilas sin el SDK.
 */
interface HomeBridge {
    val available: Boolean
    val status: String
    val devices: List<HomeDeviceUi>

    /** Debe llamarse en onCreate de la Activity (registra el flujo de permisos). */
    fun attach(activity: ComponentActivity)
    /** Pide permisos si hace falta y empieza a escuchar dispositivos. */
    fun connect(force: Boolean = false)
    fun observe(l: () -> Unit)
    fun forget(l: () -> Unit)
    fun toggle(id: String)
    fun setLevel(id: String, percent: Int)
}

object HomeBridges {
    val bridge: HomeBridge by lazy { createHomeBridge(MiauApp.instance) }
}
