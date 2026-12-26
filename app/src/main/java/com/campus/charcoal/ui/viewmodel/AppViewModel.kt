package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.campus.charcoal.data.repository.PreferencesRepository
import com.campus.charcoal.model.AppSettings
import com.campus.charcoal.model.UserProfile
import kotlinx.coroutines.flow.StateFlow

class AppViewModel(
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    val hasCompletedOnboarding: StateFlow<Boolean> = preferencesRepository.hasCompletedOnboarding
    val userProfile: StateFlow<UserProfile> = preferencesRepository.userProfile
    val settings: StateFlow<AppSettings> = preferencesRepository.settings

    fun completeOnboarding() {
        preferencesRepository.completeOnboarding()
    }

    fun saveProfile(
        displayName: String,
        handle: String,
        department: String,
        statusNote: String,
        avatarColorIndex: Int
    ) {
        val cleanedName = displayName.trim()
        val cleanedHandle = handle.trim().let { raw ->
            if (raw.isEmpty()) "" else if (raw.startsWith("@")) raw else "@$raw"
        }
        preferencesRepository.updateProfile(
            UserProfile(
                displayName = cleanedName.ifEmpty { "Campus Member" },
                handle = cleanedHandle.ifEmpty { "@campus.local" },
                department = department.trim().ifEmpty { "General" },
                statusNote = statusNote.trim().ifEmpty { "On campus · offline mesh ready" },
                avatarColorIndex = avatarColorIndex
            )
        )
        preferencesRepository.completeOnboarding()
    }

    fun toggleDarkTheme() {
        preferencesRepository.updateSettings { it.copy(darkTheme = !it.darkTheme) }
    }

    fun toggleCompactConversations() {
        preferencesRepository.updateSettings { it.copy(compactConversations = !it.compactConversations) }
    }

    fun toggleReadReceipts() {
        preferencesRepository.updateSettings { it.copy(readReceiptsEnabled = !it.readReceiptsEnabled) }
    }

    fun toggleRelayMessages() {
        preferencesRepository.updateSettings { it.copy(relayMessagesEnabled = !it.relayMessagesEnabled) }
    }

    fun toggleDiscovery() {
        preferencesRepository.updateSettings { it.copy(discoveryEnabled = !it.discoveryEnabled) }
    }

    companion object {
        fun factory(preferencesRepository: PreferencesRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AppViewModel(preferencesRepository) as T
                }
            }
    }
}
