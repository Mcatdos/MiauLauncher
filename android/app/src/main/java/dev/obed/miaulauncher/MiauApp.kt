package dev.obed.miaulauncher

import android.app.Application

class MiauApp : Application() {
    lateinit var repo: AppRepository
        private set

    /** Se incrementa cuando Ajustes cambia algo; el escritorio recarga al volver. */
    @Volatile var configVersion = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        Core.init(filesDir.absolutePath)
        repo = AppRepository(this)
        dev.obed.miaulauncher.ui.Glass.init(this)
    }

    companion object {
        lateinit var instance: MiauApp
            private set
    }
}
