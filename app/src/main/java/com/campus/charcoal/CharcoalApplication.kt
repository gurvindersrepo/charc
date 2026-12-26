package com.campus.charcoal

import android.app.Application
import com.campus.charcoal.data.repository.DemoMessengerRepository
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.data.repository.NetworkStatusRepository
import com.campus.charcoal.data.repository.PreferencesRepository

class AppContainer {
    val messengerRepository: MessengerRepository = DemoMessengerRepository()
    val preferencesRepository: PreferencesRepository = PreferencesRepository()
    val networkStatusRepository: NetworkStatusRepository = NetworkStatusRepository()
}

class CharcoalApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer()
    }
}
