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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as CharcoalApplication).container

        setContent {
            val appViewModel: AppViewModel = viewModel(
                factory = AppViewModel.factory(container.preferencesRepository)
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
