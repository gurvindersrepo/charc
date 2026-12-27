package com.campus.charcoal.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.campus.charcoal.model.AppSettings
import com.campus.charcoal.model.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

class PreferencesRepository(context: Context? = null) {

    private val prefs: SharedPreferences? = context?.applicationContext
        ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _localNodeId = MutableStateFlow(loadOrCreateNodeId())
    val localNodeId: StateFlow<String> = _localNodeId.asStateFlow()

    private val _hasCompletedOnboarding = MutableStateFlow(
        prefs?.getBoolean(KEY_ONBOARDING_DONE, false) ?: false
    )
    val hasCompletedOnboarding: StateFlow<Boolean> = _hasCompletedOnboarding.asStateFlow()

    private val _userProfile = MutableStateFlow(loadProfile())
    val userProfile: StateFlow<UserProfile> = _userProfile.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    // Persistent mapping between stable nodeId and Bluetooth MAC address so
    // switching between Bluetooth and Wi-Fi Direct never creates duplicate chats after disconnect.
    private val nodeToBtLock = Any()
    private val nodeToBtMap = mutableMapOf<String, String>()
    private val btToNodeMap = mutableMapOf<String, String>()

    init {
        loadPeerMappings()
    }

    fun recordPeerMapping(nodeId: String, btAddress: String) {
        if (!nodeId.startsWith("node-") || btAddress.isBlank() || btAddress.startsWith("wifi:") || btAddress.startsWith("node-")) {
            return
        }
        val normAddr = btAddress.uppercase()
        synchronized(nodeToBtLock) {
            nodeToBtMap[nodeId] = normAddr
            btToNodeMap[normAddr] = nodeId
            prefs?.edit()
                ?.putString("$KEY_NODE_TO_BT_PREFIX$nodeId", normAddr)
                ?.putString("$KEY_BT_TO_NODE_PREFIX$normAddr", nodeId)
                ?.apply()
        }
    }

    fun getBtAddressForNode(nodeId: String): String? = synchronized(nodeToBtLock) {
        nodeToBtMap[nodeId] ?: prefs?.getString("$KEY_NODE_TO_BT_PREFIX$nodeId", null)
    }

    fun getNodeIdForBtAddress(btAddress: String): String? = synchronized(nodeToBtLock) {
        val normAddr = btAddress.uppercase()
        btToNodeMap[normAddr] ?: prefs?.getString("$KEY_BT_TO_NODE_PREFIX$normAddr", null)
    }

    private fun loadPeerMappings() {
        val all = prefs?.all ?: return
        synchronized(nodeToBtLock) {
            all.forEach { (key, value) ->
                val str = value as? String ?: return@forEach
                when {
                    key.startsWith(KEY_NODE_TO_BT_PREFIX) -> {
                        val nodeId = key.removePrefix(KEY_NODE_TO_BT_PREFIX)
                        nodeToBtMap[nodeId] = str.uppercase()
                    }
                    key.startsWith(KEY_BT_TO_NODE_PREFIX) -> {
                        val addr = key.removePrefix(KEY_BT_TO_NODE_PREFIX).uppercase()
                        btToNodeMap[addr] = str
                    }
                }
            }
        }
    }

    fun completeOnboarding() {
        _hasCompletedOnboarding.value = true
        prefs?.edit()?.putBoolean(KEY_ONBOARDING_DONE, true)?.apply()
    }

    fun updateProfile(profile: UserProfile) {
        _userProfile.value = profile
        prefs?.edit()
            ?.putString(KEY_DISPLAY_NAME, profile.displayName)
            ?.putString(KEY_HANDLE, profile.handle)
            ?.putString(KEY_DEPARTMENT, profile.department)
            ?.putString(KEY_STATUS_NOTE, profile.statusNote)
            ?.putInt(KEY_AVATAR_COLOR, profile.avatarColorIndex)
            ?.putString(KEY_AVATAR_PATH, profile.avatarLocalPath)
            ?.putString(KEY_AVATAR_SHA256, profile.avatarSha256)
            ?.apply()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _settings.update { current ->
            val next = transform(current)
            prefs?.edit()
                ?.putBoolean(KEY_DARK_THEME, next.darkTheme)
                ?.putBoolean(KEY_COMPACT_LIST, next.compactConversations)
                ?.putBoolean(KEY_READ_RECEIPTS, next.readReceiptsEnabled)
                ?.putBoolean(KEY_RELAY_ENABLED, next.relayMessagesEnabled)
                ?.putBoolean(KEY_DISCOVERY_ENABLED, next.discoveryEnabled)
                ?.apply()
            next
        }
    }

    private fun loadProfile(): UserProfile {
        val p = prefs ?: return UserProfile()
        return UserProfile(
            displayName = p.getString(KEY_DISPLAY_NAME, "").orEmpty(),
            handle = p.getString(KEY_HANDLE, "").orEmpty(),
            department = p.getString(KEY_DEPARTMENT, "").orEmpty(),
            statusNote = p.getString(KEY_STATUS_NOTE, "On campus · offline mesh ready")
                ?: "On campus · offline mesh ready",
            avatarColorIndex = p.getInt(KEY_AVATAR_COLOR, 0),
            avatarLocalPath = p.getString(KEY_AVATAR_PATH, null),
            avatarSha256 = p.getString(KEY_AVATAR_SHA256, null)
        )
    }

    private fun loadOrCreateNodeId(): String {
        val p = prefs ?: return "node-${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val existing = p.getString(KEY_LOCAL_NODE_ID, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val generated = "node-${UUID.randomUUID().toString().replace("-", "").take(12)}"
        p.edit().putString(KEY_LOCAL_NODE_ID, generated).apply()
        return generated
    }

    private fun loadSettings(): AppSettings {
        val p = prefs ?: return AppSettings()
        return AppSettings(
            darkTheme = p.getBoolean(KEY_DARK_THEME, true),
            compactConversations = p.getBoolean(KEY_COMPACT_LIST, false),
            readReceiptsEnabled = p.getBoolean(KEY_READ_RECEIPTS, true),
            relayMessagesEnabled = p.getBoolean(KEY_RELAY_ENABLED, true),
            discoveryEnabled = p.getBoolean(KEY_DISCOVERY_ENABLED, true)
        )
    }

    companion object {
        private const val PREFS_NAME = "charcoal_prefs"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_LOCAL_NODE_ID = "local_node_id"
        private const val KEY_NODE_TO_BT_PREFIX = "map_node_bt_"
        private const val KEY_BT_TO_NODE_PREFIX = "map_bt_node_"
        private const val KEY_DISPLAY_NAME = "profile_display_name"
        private const val KEY_HANDLE = "profile_handle"
        private const val KEY_DEPARTMENT = "profile_department"
        private const val KEY_STATUS_NOTE = "profile_status_note"
        private const val KEY_AVATAR_COLOR = "profile_avatar_color"
        private const val KEY_AVATAR_PATH = "profile_avatar_path"
        private const val KEY_AVATAR_SHA256 = "profile_avatar_sha256"
        private const val KEY_DARK_THEME = "settings_dark_theme"
        private const val KEY_COMPACT_LIST = "settings_compact_list"
        private const val KEY_READ_RECEIPTS = "settings_read_receipts"
        private const val KEY_RELAY_ENABLED = "settings_relay_enabled"
        private const val KEY_DISCOVERY_ENABLED = "settings_discovery_enabled"
    }
}
