package com.campus.charcoal.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.campus.charcoal.AppContainer
import com.campus.charcoal.data.group.GroupMember
import com.campus.charcoal.data.group.GroupProtocol
import com.campus.charcoal.ui.screens.ChatScreen
import com.campus.charcoal.ui.screens.ConnectionStatusScreen
import com.campus.charcoal.ui.screens.ConversationsScreen
import com.campus.charcoal.ui.screens.CreateGroupScreen
import com.campus.charcoal.ui.screens.GroupDetailsScreen
import com.campus.charcoal.ui.screens.NearbyScreen
import com.campus.charcoal.ui.screens.NewConversationScreen
import com.campus.charcoal.ui.screens.OnboardingScreen
import com.campus.charcoal.ui.screens.ProfileSetupScreen
import com.campus.charcoal.ui.screens.ProfileViewScreen
import com.campus.charcoal.ui.screens.SearchConversationsScreen
import com.campus.charcoal.ui.screens.SettingsScreen
import com.campus.charcoal.ui.screens.SplashScreen
import com.campus.charcoal.ui.viewmodel.AppViewModel
import com.campus.charcoal.ui.viewmodel.ChatViewModel
import com.campus.charcoal.ui.viewmodel.ConnectionStatusViewModel
import com.campus.charcoal.ui.viewmodel.ConversationsViewModel
import com.campus.charcoal.ui.viewmodel.NearbyViewModel
import com.campus.charcoal.ui.viewmodel.NewConversationViewModel
import com.campus.charcoal.ui.viewmodel.SearchViewModel
import com.campus.charcoal.ui.viewmodel.resolveChatPeerStatus

@Composable
fun CharcoalNavHost(
    container: AppContainer,
    appViewModel: AppViewModel,
    deepLinkConversationId: String? = null,
    onConsumeDeepLink: () -> Unit = {}
) {
    val navController = rememberNavController()
    val hasCompletedOnboarding by appViewModel.hasCompletedOnboarding.collectAsStateWithLifecycle()
    val userProfile by appViewModel.userProfile.collectAsStateWithLifecycle()
    val settings by appViewModel.settings.collectAsStateWithLifecycle()

    LaunchedEffect(deepLinkConversationId) {
        // Wait until Splash finishes so the cold-start splash timer cannot override the deep link
        val currentRoute = navController.currentBackStackEntry?.destination?.route
        if (!deepLinkConversationId.isNullOrBlank() && currentRoute != null && currentRoute != Routes.SPLASH) {
            navController.navigate(Routes.chat(deepLinkConversationId)) {
                launchSingleTop = true
            }
            onConsumeDeepLink()
        }
    }

    NavHost(
        navController = navController,
        startDestination = Routes.SPLASH,
        enterTransition = {
            fadeIn(animationSpec = tween(210)) +
                slideInHorizontally(animationSpec = tween(240)) { width -> width / 12 }
        },
        exitTransition = {
            fadeOut(animationSpec = tween(160))
        },
        popEnterTransition = {
            fadeIn(animationSpec = tween(190)) +
                slideInHorizontally(animationSpec = tween(220)) { width -> -width / 16 }
        },
        popExitTransition = {
            fadeOut(animationSpec = tween(180)) +
                slideOutHorizontally(animationSpec = tween(220)) { width -> width / 10 }
        }
    ) {
        composable(
            route = Routes.SPLASH,
            enterTransition = { fadeIn(tween(200)) },
            exitTransition = { fadeOut(tween(260)) }
        ) {
            SplashScreen(
                onFinished = {
                    val destination = if (hasCompletedOnboarding) Routes.CONVERSATIONS else Routes.ONBOARDING
                    navController.navigate(destination) {
                        popUpTo(Routes.SPLASH) { inclusive = true }
                    }
                    if (!deepLinkConversationId.isNullOrBlank() && hasCompletedOnboarding) {
                        navController.navigate(Routes.chat(deepLinkConversationId)) {
                            launchSingleTop = true
                        }
                        onConsumeDeepLink()
                    }
                }
            )
        }

        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                onContinue = {
                    navController.navigate(Routes.PROFILE_SETUP)
                },
                onSkip = {
                    appViewModel.completeOnboarding()
                    navController.navigate(Routes.CONVERSATIONS) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.PROFILE_SETUP) {
            ProfileSetupScreen(
                existingProfile = userProfile,
                isEditing = false,
                onBack = { navController.popBackStack() },
                onSave = { name, handle, dept, note, colorIndex ->
                    appViewModel.saveProfile(name, handle, dept, note, colorIndex)
                    navController.navigate(Routes.CONVERSATIONS) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                }
            )
        }

        composable(Routes.PROFILE_VIEW) {
            ProfileViewScreen(
                userProfile = userProfile,
                onBack = { navController.popBackStack() },
                onOpenSettings = {
                    navController.navigate(Routes.SETTINGS)
                }
            )
        }

        composable(Routes.PROFILE_EDIT) {
            ProfileSetupScreen(
                existingProfile = userProfile,
                isEditing = true,
                onBack = { navController.popBackStack() },
                onUpdateAvatar = appViewModel::updateProfileAvatar,
                onSave = { name, handle, dept, note, colorIndex ->
                    appViewModel.saveProfile(name, handle, dept, note, colorIndex)
                    navController.popBackStack()
                }
            )
        }

        composable(Routes.CONVERSATIONS) {
            val viewModel: ConversationsViewModel = viewModel(
                factory = ConversationsViewModel.factory(
                    messengerRepository = container.messengerRepository,
                    networkStatusRepository = container.networkStatusRepository
                )
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            ConversationsScreen(
                uiState = uiState,
                userProfile = userProfile,
                compactMode = settings.compactConversations,
                onConversationClick = { convId ->
                    navController.navigate(Routes.chat(convId))
                },
                onTogglePin = viewModel::togglePin,
                onDeleteConversation = viewModel::deleteConversation,
                onDeleteConversations = viewModel::deleteConversations,
                onSearchClick = {
                    navController.navigate(Routes.SEARCH)
                },
                onNewConversationClick = {
                    navController.navigate(Routes.NEW_CONVERSATION)
                },
                onProfileClick = {
                    navController.navigate(Routes.PROFILE_VIEW)
                },
                onNearbyClick = {
                    navController.navigate(Routes.NEARBY)
                },
                onCreateGroupClick = {
                    navController.navigate(Routes.CREATE_GROUP)
                },
                onSettingsClick = {
                    navController.navigate(Routes.SETTINGS)
                },
                onNetworkStatusClick = {
                    navController.navigate(Routes.CONNECTION_STATUS)
                }
            )
        }

        composable(
            route = Routes.CHAT,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType })
        ) { backStackEntry ->
            val conversationId = backStackEntry.arguments?.getString("conversationId") ?: return@composable
            val viewModel: ChatViewModel = viewModel(
                key = "chat_$conversationId",
                factory = ChatViewModel.factory(
                    conversationId = conversationId,
                    messengerRepository = container.messengerRepository,
                    transport = container.offlineTransport
                )
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val wifiDirectStatus by container.wifiDirectTransport.status.collectAsStateWithLifecycle()
            val topologyStatus by container.peerTopologyTracker.status.collectAsStateWithLifecycle()
            val contactHandle = uiState.conversation?.contact?.handle.orEmpty()

            val resolvedNodeId = when {
                contactHandle.isBlank() -> null
                contactHandle.startsWith("node-") -> contactHandle
                else -> container.offlineTransport.getVerifiedNodeIdForAddress(contactHandle)
                    ?: topologyStatus.connectedPeers.firstOrNull {
                        it.address.equals(contactHandle, ignoreCase = true)
                    }?.nodeId
                    ?: container.preferencesRepository.getNodeIdForBtAddress(contactHandle)
            }
            val resolvedBtAddress = when {
                contactHandle.isBlank() -> null
                !contactHandle.startsWith("node-") -> contactHandle
                else -> container.offlineTransport.getVerifiedAddressForNode(contactHandle)
                    ?: container.preferencesRepository.getBtAddressForNode(contactHandle)
            }
            val connectedBtNodeIds = uiState.transportStatus.connectedPeers
                .mapNotNull { peer ->
                    container.offlineTransport.getVerifiedNodeIdForAddress(peer.address)
                        ?: topologyStatus.connectedPeers.firstOrNull {
                            it.address.equals(peer.address, ignoreCase = true)
                        }?.nodeId
                        ?: container.preferencesRepository.getNodeIdForBtAddress(peer.address)
                }
                .toSet()

            val wifiConnectedNodeIds = buildSet {
                addAll(wifiDirectStatus.connectedNodeIds)
                wifiDirectStatus.connectedNodeId?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (resolvedNodeId != null && container.wifiDirectTransport.isConnectedToNode(resolvedNodeId)) {
                    add(resolvedNodeId)
                }
            }

            val peerConnectionStatus = resolveChatPeerStatus(
                contactHandle = contactHandle,
                resolvedNodeId = resolvedNodeId,
                resolvedBtAddress = resolvedBtAddress,
                transportStatus = uiState.transportStatus,
                wifiConnectedNodeIds = wifiConnectedNodeIds,
                topologyStatus = topologyStatus,
                connectedBtNodeIds = connectedBtNodeIds
            )

            ChatScreen(
                uiState = uiState,
                peerConnectionStatus = peerConnectionStatus,
                isConnectedViaWifiDirect = peerConnectionStatus.isConnectedViaWifiDirect,
                onBack = { navController.popBackStack() },
                onComposerTextChange = viewModel::onComposerTextChange,
                onSend = viewModel::sendMessage,
                onSendImage = viewModel::sendImage,
                onSendAudio = viewModel::sendAudio,
                onStartReply = viewModel::startReply,
                onClearReply = viewModel::clearReply,
                onToggleReaction = viewModel::toggleReaction,
                onCancelTransfer = viewModel::cancelTransfer,
                onRetryMessage = viewModel::retryMessage,
                onReconnectPeer = { viewModel.reconnectPeer(resolvedBtAddress) },
                onDisconnectPeer = {
                    if (peerConnectionStatus.isConnectedViaWifiDirect) {
                        container.wifiDirectTransport.disconnect()
                    }
                    if (peerConnectionStatus.isConnectedViaBluetooth) {
                        container.offlineTransport.disconnectPeer(resolvedBtAddress ?: contactHandle)
                    }
                },
                onToggleEmojiBar = viewModel::toggleEmojiBar,
                onNetworkStatusClick = {
                    navController.navigate(Routes.CONNECTION_STATUS)
                },
                onOpenGroupDetails = { groupId ->
                    navController.navigate(Routes.groupDetails(groupId))
                }
            )
        }

        composable(Routes.CREATE_GROUP) {
            val scope = rememberCoroutineScope()
            val topologyStatus by container.peerTopologyTracker.status.collectAsStateWithLifecycle()
            val localNodeId = container.preferencesRepository.localNodeId.value
            val availablePeers = topologyStatus.knownPeers
                .filter { it.nodeId != localNodeId && it.nodeId.startsWith("node-") }
                .map { peer ->
                    GroupMember(peerId = peer.nodeId, displayName = peer.displayName)
                }
                .distinctBy { it.peerId }

            CreateGroupScreen(
                availablePeers = availablePeers,
                onCreateGroup = { name, selectedMembers ->
                    scope.launch {
                        val created = container.hybridMessengerRepository.createGroup(name, selectedMembers)
                        if (created != null) {
                            navController.popBackStack()
                            navController.navigate(Routes.chat(GroupProtocol.conversationIdFor(created.groupId)))
                        }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.GROUP_DETAILS,
            arguments = listOf(navArgument("groupId") { type = NavType.StringType })
        ) { backStackEntry ->
            val groupId = backStackEntry.arguments?.getString("groupId") ?: return@composable
            val scope = rememberCoroutineScope()
            val group by container.hybridMessengerRepository.observeGroup(groupId)
                .collectAsStateWithLifecycle(initialValue = null)
            val topologyStatus by container.peerTopologyTracker.status.collectAsStateWithLifecycle()
            val localNodeId = container.preferencesRepository.localNodeId.value
            val existingIds = group?.members?.map { it.peerId }?.toSet().orEmpty()
            val availableToAdd = topologyStatus.knownPeers
                .filter { it.nodeId != localNodeId && it.nodeId.startsWith("node-") && it.nodeId !in existingIds }
                .map { GroupMember(peerId = it.nodeId, displayName = it.displayName) }
                .distinctBy { it.peerId }

            GroupDetailsScreen(
                group = group,
                localNodeId = localNodeId,
                availablePeersToAdd = availableToAdd,
                onAddMembers = { members ->
                    scope.launch {
                        container.hybridMessengerRepository.addMembersToGroup(groupId, members)
                    }
                },
                onRemoveMember = { peerId ->
                    scope.launch {
                        container.hybridMessengerRepository.removeMemberFromGroup(groupId, peerId)
                    }
                },
                onRenameGroup = { newName ->
                    scope.launch {
                        container.hybridMessengerRepository.renameGroup(groupId, newName)
                    }
                },
                onLeaveGroup = {
                    scope.launch {
                        container.hybridMessengerRepository.leaveGroup(groupId)
                        navController.popBackStack(Routes.CONVERSATIONS, inclusive = false)
                    }
                },
                onDeleteGroup = {
                    scope.launch {
                        container.hybridMessengerRepository.deleteGroupLocally(groupId)
                        navController.popBackStack(Routes.CONVERSATIONS, inclusive = false)
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.NEW_CONVERSATION) {
            val viewModel: NewConversationViewModel = viewModel(
                factory = NewConversationViewModel.factory(container.messengerRepository)
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            NewConversationScreen(
                uiState = uiState,
                onQueryChange = viewModel::onQueryChange,
                onContactClick = { contactId ->
                    viewModel.startOrGetConversation(contactId) { conversationId ->
                        navController.navigate(Routes.chat(conversationId)) {
                            popUpTo(Routes.NEW_CONVERSATION) { inclusive = true }
                        }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SEARCH) {
            val viewModel: SearchViewModel = viewModel(
                factory = SearchViewModel.factory(container.messengerRepository)
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            SearchConversationsScreen(
                uiState = uiState,
                onQueryChange = viewModel::onQueryChange,
                onConversationClick = { convId ->
                    navController.navigate(Routes.chat(convId))
                },
                onContactClick = { contactId ->
                    viewModel.startOrGetConversation(contactId) { convId ->
                        navController.navigate(Routes.chat(convId))
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                userProfile = userProfile,
                settings = settings,
                onBack = { navController.popBackStack() },
                onEditProfile = { navController.navigate(Routes.PROFILE_EDIT) },
                onNetworkStatusClick = { navController.navigate(Routes.CONNECTION_STATUS) },
                onToggleDarkTheme = appViewModel::toggleDarkTheme,
                onToggleCompactConversations = appViewModel::toggleCompactConversations,
                onToggleReadReceipts = appViewModel::toggleReadReceipts,
                onToggleRelayMessages = appViewModel::toggleRelayMessages,
                onToggleDiscovery = appViewModel::toggleDiscovery
            )
        }

        composable(Routes.NEARBY) {
            val viewModel: NearbyViewModel = viewModel(
                factory = NearbyViewModel.factory(
                    transport = container.offlineTransport,
                    messengerRepository = container.hybridMessengerRepository
                )
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val wifiDirectStatus by container.wifiDirectTransport.status.collectAsStateWithLifecycle()

            NearbyScreen(
                uiState = uiState,
                onRefresh = viewModel::refreshEnvironment,
                onStartDiscovery = viewModel::startDiscovery,
                onStopDiscovery = viewModel::stopDiscovery,
                onStartListening = viewModel::startListening,
                onConnectPeer = viewModel::connect,
                onCancelConnection = viewModel::cancelConnection,
                onDisconnect = viewModel::disconnect,
                onOpenPeerChat = { peer ->
                    viewModel.openConversationFor(peer) { convId ->
                        navController.navigate(Routes.chat(convId))
                    }
                },
                wifiDirectStatus = wifiDirectStatus,
                onStartWifiDiscovery = container.wifiDirectTransport::startDiscovery,
                onStopWifiDiscovery = container.wifiDirectTransport::stopDiscovery,
                onConnectWifiPeer = container.wifiDirectTransport::connect,
                onDisconnectWifi = container.wifiDirectTransport::disconnect,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.CONNECTION_STATUS) {
            val viewModel: ConnectionStatusViewModel = viewModel(
                factory = ConnectionStatusViewModel.factory(
                    networkStatusRepository = container.networkStatusRepository,
                    transport = container.offlineTransport,
                    messengerRepository = container.hybridMessengerRepository,
                    topologyTracker = container.peerTopologyTracker
                )
            )
            val networkInfo by viewModel.networkInfo.collectAsStateWithLifecycle()
            val transportStatus by viewModel.transportStatus.collectAsStateWithLifecycle()
            val meshNetworkStatus by viewModel.meshNetworkStatus.collectAsStateWithLifecycle()
            val reconnectedFailedCount by viewModel.reconnectedFailedCount.collectAsStateWithLifecycle()

            ConnectionStatusScreen(
                networkInfo = networkInfo,
                transportStatus = transportStatus,
                meshNetworkStatus = meshNetworkStatus,
                reconnectedFailedCount = reconnectedFailedCount,
                onRefresh = viewModel::refreshEnvironment,
                onStartDiscovery = viewModel::startDiscovery,
                onStopDiscovery = viewModel::stopDiscovery,
                onStartListening = viewModel::startListening,
                onStopListening = viewModel::stopListening,
                onConnectPeer = viewModel::connect,
                onDisconnect = viewModel::disconnect,
                onDisconnectPeer = viewModel::disconnectPeer,
                onOpenPeerChat = { peer ->
                    viewModel.openConversationIdFor(peer) { convId ->
                        navController.navigate(Routes.chat(convId))
                    }
                },
                onOpenRelayedChat = { remotePeer ->
                    viewModel.openRelayedConversationIdFor(
                        nodeId = remotePeer.nodeId,
                        displayName = remotePeer.displayName,
                        hopDistance = remotePeer.hopDistance
                    ) { convId ->
                        navController.navigate(Routes.chat(convId))
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }
    }
}
