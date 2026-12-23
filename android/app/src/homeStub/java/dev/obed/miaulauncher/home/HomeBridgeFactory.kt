package dev.obed.miaulauncher.home

import android.content.Context
import androidx.activity.ComponentActivity

/** Se usa cuando se compila con miau.homeSdk=false. */
fun createHomeBridge(ctx: Context): HomeBridge = object : HomeBridge {
    override val available = false
    override val status = "Compilado sin el SDK de Google Home. Instálalo y pon miau.homeSdk=true (ver README)."
    override val devices = emptyList<HomeDeviceUi>()
    override fun attach(activity: ComponentActivity) {}
    override fun connect(force: Boolean) {}
    override fun observe(l: () -> Unit) {}
    override fun forget(l: () -> Unit) {}
    override fun toggle(id: String) {}
    override fun setLevel(id: String, percent: Int) {}
}
