package com.campus.charcoal

import android.app.Application
import com.campus.charcoal.data.repository.DemoMessengerRepository
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.data.repository.NetworkStatusRepository
import com.campus.charcoal.data.repository.PreferencesRepository
import com.campus.charcoal.data.transport.BluetoothRfcommTransport

class AppContainer(application: Application) {
    val preferencesRepository: PreferencesRepository = PreferencesRepository()
    val offlineTransport: BluetoothRfcommTransport = BluetoothRfcommTransport(application)
    val networkStatusRepository: NetworkStatusRepository = NetworkStatusRepository(offlineTransport)
    private val demoMessengerRepository: DemoMessengerRepository = DemoMessengerRepository()
    val hybridMessengerRepository: HybridMessengerRepository = HybridMessengerRepository(
        demoRepository = demoMessengerRepository,
        transport = offlineTransport,
        preferencesRepository = preferencesRepository
    )
    val messengerRepository: MessengerRepository = hybridMessengerRepository
}

class CharcoalApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
