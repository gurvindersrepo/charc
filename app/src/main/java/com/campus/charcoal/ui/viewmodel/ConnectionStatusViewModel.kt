package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.campus.charcoal.data.repository.NetworkStatusRepository
import com.campus.charcoal.model.NetworkInfo
import kotlinx.coroutines.flow.StateFlow

class ConnectionStatusViewModel(
    networkStatusRepository: NetworkStatusRepository
) : ViewModel() {

    val networkInfo: StateFlow<NetworkInfo> = networkStatusRepository.networkInfo

    companion object {
        fun factory(networkStatusRepository: NetworkStatusRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ConnectionStatusViewModel(networkStatusRepository) as T
                }
            }
    }
}
