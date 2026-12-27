package com.campus.charcoal

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.campus.charcoal.data.notifications.MessageNotificationManager
import com.campus.charcoal.ui.navigation.CharcoalNavHost
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.viewmodel.AppViewModel
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val pendingNotificationConversationId = MutableStateFlow<String?>(null)

    override fun onResume() {
        super.onResume()
        val container = (application as CharcoalApplication).container
        container.offlineTransport.refreshEnvironment()
        if (com.campus.charcoal.data.transport.BluetoothPermissions.hasConnectPermission(this)) {
            container.offlineTransport.startListening()
            com.campus.charcoal.data.transport.CharcoalConnectionService.startIfPermitted(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureNotificationIntent(intent)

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
            val deepLinkConvId by pendingNotificationConversationId.collectAsStateWithLifecycle()

            CharcoalTheme(darkTheme = settings.darkTheme) {
                CharcoalNavHost(
                    container = container,
                    appViewModel = appViewModel,
                    deepLinkConversationId = deepLinkConvId,
                    onConsumeDeepLink = { pendingNotificationConversationId.value = null }
                )
            }
        }
    }

    private fun captureNotificationIntent(intent: Intent?) {
        val convId = intent?.getStringExtra(MessageNotificationManager.EXTRA_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
        if (convId != null) {
            pendingNotificationConversationId.value = convId
        }
    }
}
