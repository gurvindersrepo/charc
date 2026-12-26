package com.campus.charcoal

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.campus.charcoal.ui.navigation.CharcoalNavHost
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.viewmodel.AppViewModel

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        // Automatically listen for incoming RFCOMM connections from previously connected
        // peers whenever Bluetooth is enabled and permitted — no discoverability prompt needed.
        val container = (application as CharcoalApplication).container
        container.offlineTransport.refreshEnvironment()
        if (com.campus.charcoal.data.transport.BluetoothPermissions.hasConnectPermission(this)) {
            container.offlineTransport.startListening()
            com.campus.charcoal.data.transport.CharcoalConnectionService.startIfPermitted(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as CharcoalApplication).container

        setContent {
            val appViewModel: AppViewModel = viewModel(
                factory = AppViewModel.factory(
                    preferencesRepository = container.preferencesRepository,
                    imageStorage = container.imageStorage,
                    transport = container.offlineTransport
                )
            )
            val settings by appViewModel.settings.collectAsStateWithLifecycle()

            CharcoalTheme(darkTheme = settings.darkTheme) {
                CharcoalNavHost(
                    container = container,
                    appViewModel = appViewModel
                )
            }
        }
    }
}
