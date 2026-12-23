package dev.obed.miaulauncher.home

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import com.google.home.FactoryRegistry
import com.google.home.Home
import com.google.home.HomeClient
import com.google.home.HomeConfig
import com.google.home.HomeDevice
import com.google.home.HomeException
import com.google.home.PermissionsResultStatus
import com.google.home.PermissionsState
import com.google.home.matter.standard.BooleanState
import com.google.home.matter.standard.ColorControl
import com.google.home.matter.standard.ColorTemperatureLightDevice
import com.google.home.matter.standard.ContactSensorDevice
import com.google.home.matter.standard.DimmableLightDevice
import com.google.home.matter.standard.DimmablePlugInUnitDevice
import com.google.home.matter.standard.ExtendedColorLightDevice
import com.google.home.matter.standard.LevelControl
import com.google.home.matter.standard.LevelControlTrait
import com.google.home.matter.standard.OccupancySensing
import com.google.home.matter.standard.OccupancySensorDevice
import com.google.home.matter.standard.OnOff
import com.google.home.matter.standard.OnOffLightDevice
import com.google.home.matter.standard.OnOffLightSwitchDevice
import com.google.home.matter.standard.OnOffPluginUnitDevice
import com.google.home.matter.standard.TemperatureMeasurement
import com.google.home.matter.standard.TemperatureSensorDevice
import com.google.home.matter.standard.Thermostat
import com.google.home.matter.standard.ThermostatDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArraySet

fun createHomeBridge(ctx: Context): HomeBridge = GoogleHomeBridge(ctx.applicationContext)

/**
 * Puente real con Google Home APIs (beta). Requiere:
 *  - SDK play-services-home(+types) en ~/.m2, miau.homeSdk=true
 *  - Proyecto en Google Cloud con OAuth (paquete dev.obed.miaulauncher + SHA-1) — ver README.
 * Mantener una sola instancia de HomeClient (lo pide Google).
 */
private class GoogleHomeBridge(ctx: Context) : HomeBridge {
    private val registry = FactoryRegistry(
        traits = listOf(OnOff, LevelControl, ColorControl, BooleanState, OccupancySensing, TemperatureMeasurement, Thermostat),
        types = listOf(
            OnOffLightDevice, DimmableLightDevice, ColorTemperatureLightDevice, ExtendedColorLightDevice,
            OnOffPluginUnitDevice, DimmablePlugInUnitDevice, OnOffLightSwitchDevice,
            ContactSensorDevice, OccupancySensorDevice, TemperatureSensorDevice, ThermostatDevice,
        ),
    )
    private val client: HomeClient = Home.getClient(ctx, HomeConfig(coroutineContext = Dispatchers.IO, factoryRegistry = registry))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    private val state = LinkedHashMap<String, HomeDeviceUi>()
    private val onOffTraits = HashMap<String, OnOff>()
    private val levelTraits = HashMap<String, LevelControl>()
    private val deviceJobs = HashMap<String, Job>()
    private var roomNames: Map<Any, String> = emptyMap()
    private var started = false

    override val available = true
    override var status = "Sin conectar"; private set
    override val devices: List<HomeDeviceUi> get() = state.values.sortedWith(compareBy({ it.room }, { it.name }))

    override fun attach(activity: ComponentActivity) {
        client.registerActivityResultCallerForPermissions(activity)
    }

    override fun connect(force: Boolean) {
        scope.launch {
            try {
                val current = client.hasPermissions().first { it != PermissionsState.PERMISSIONS_STATE_UNINITIALIZED }
                if (current != PermissionsState.GRANTED || force) {
                    status = "Esperando permiso de Google Home…"; publish()
                    val r = client.requestPermissions()
                    if (r.status != PermissionsResultStatus.SUCCESS) {
                        status = "Permiso no concedido (${r.status})"; publish(); return@launch
                    }
                }
                start()
            } catch (e: HomeException) {
                status = "Error de Google Home: ${e.message}"; publish()
            } catch (e: Exception) {
                status = "Error: ${e.message}"; publish()
            }
        }
    }

    private suspend fun start() {
        if (started) return
        val structure = client.structures().list().firstOrNull()
        if (structure == null) {
            status = "Tu cuenta no tiene casas en Google Home"; publish(); return
        }
        started = true
        status = "Conectado a ${structure.name}"
        publish()
        scope.launch {
            structure.rooms().collect { rooms ->
                roomNames = rooms.associate { it.id as Any to it.name }
                publish()
            }
        }
        scope.launch {
            structure.devices().collect { set ->
                val ids = set.map { it.id.id }.toSet()
                (deviceJobs.keys - ids).forEach { id ->
                    deviceJobs.remove(id)?.cancel(); state.remove(id); onOffTraits.remove(id); levelTraits.remove(id)
                }
                for (d in set) if (d.id.id !in deviceJobs) deviceJobs[d.id.id] = scope.launch { watch(d) }
                publish()
            }
        }
    }

    /** Escucha los tipos/rasgos del dispositivo: cada cambio de estado vuelve a emitir. */
    private suspend fun watch(d: HomeDevice) {
        val id = d.id.id
        d.types().collect { types ->
            val traits = types.flatMap { it.traits() }
            val onOff = traits.filterIsInstance<OnOff>().firstOrNull()
            val level = traits.filterIsInstance<LevelControl>().firstOrNull()
            val temp = traits.filterIsInstance<TemperatureMeasurement>().firstOrNull()
            val contact = traits.filterIsInstance<BooleanState>().firstOrNull()
            val occ = traits.filterIsInstance<OccupancySensing>().firstOrNull()
            onOff?.let { onOffTraits[id] = it } ?: onOffTraits.remove(id)
            level?.let { levelTraits[id] = it } ?: levelTraits.remove(id)

            val factories = types.map { it.factory }
            val kind = when {
                factories.any { it == OnOffPluginUnitDevice || it == DimmablePlugInUnitDevice } -> "plug"
                factories.any { it == OnOffLightSwitchDevice } -> "switch"
                factories.any { it == ThermostatDevice } -> "thermostat"
                level != null || factories.any { it == OnOffLightDevice } -> "light"
                temp != null || contact != null || occ != null -> "sensor"
                else -> "other"
            }
            val reading = when {
                temp?.measuredValue != null -> "%.1f °C".format(temp.measuredValue!!.toInt() / 100f)
                contact?.stateValue != null -> if (contact.stateValue == true) "Cerrado" else "Abierto"
                occ != null -> "Presencia: ${occ.occupancy}"
                else -> null
            }
            val online = !d.sourceConnectivity.connectivityState.toString().contains("OFFLINE", ignoreCase = true)
            state[id] = HomeDeviceUi(
                id = id,
                name = d.name,
                room = d.roomId?.let { roomNames[it as Any] } ?: "",
                on = onOff?.onOff,
                level = level?.currentLevel?.let { (it.toInt() * 100 / 254).coerceIn(0, 100) },
                kind = kind,
                online = online,
                reading = reading,
            )
            publish()
        }
    }

    override fun toggle(id: String) {
        val t = onOffTraits[id] ?: return
        scope.launch {
            try {
                if (t.supports(OnOff.Command.Toggle)) t.toggle()
                else if (t.onOff == true) t.off() else t.on()
            } catch (e: HomeException) {
                status = "No se pudo cambiar: ${e.message}"; publish()
            }
        }
    }

    override fun setLevel(id: String, percent: Int) {
        val t = levelTraits[id] ?: return
        scope.launch {
            try {
                t.moveToLevelWithOnOff(
                    level = (percent * 254 / 100).coerceIn(1, 254).toUByte(),
                    transitionTime = null,
                    optionsMask = LevelControlTrait.OptionsBitmap(),
                    optionsOverride = LevelControlTrait.OptionsBitmap(),
                )
            } catch (e: HomeException) {
                status = "No se pudo ajustar: ${e.message}"; publish()
            }
        }
    }

    override fun observe(l: () -> Unit) { listeners.add(l) }
    override fun forget(l: () -> Unit) { listeners.remove(l) }
    private fun publish() = main.post { listeners.forEach { it() } }
}
