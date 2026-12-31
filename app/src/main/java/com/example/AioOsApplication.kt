package com.example

import android.app.Application
import com.example.data.AioOsDatabase
import com.example.data.AppPreferencesRepository
import com.example.data.VmRepository
import com.example.vm.VmSessionManager

class AppContainer(application: Application) {
    val database: AioOsDatabase = AioOsDatabase.getInstance(application)
    val vmRepository: VmRepository = VmRepository(
        vmDao = database.vmDao(),
        snapshotDao = database.snapshotDao(),
        logDao = database.logDao()
    )
    val preferencesRepository: AppPreferencesRepository = AppPreferencesRepository(application)
    val sessionManager: VmSessionManager = VmSessionManager(application, vmRepository)
}

class AioOsApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
