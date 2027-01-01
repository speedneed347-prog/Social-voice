package com.example.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ui.components.AppIcons
import com.example.ui.navigation.AddContactRoute
import com.example.ui.navigation.BlockedContactsRoute
import com.example.ui.navigation.ChatRoute
import com.example.ui.navigation.ContactVerificationRoute
import com.example.ui.navigation.CreateContactIdRoute
import com.example.ui.navigation.DiagnosticsRoute
import com.example.ui.navigation.DiscoverRoute
import com.example.ui.navigation.FileTransfersRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.MyContactIdRoute
import com.example.ui.navigation.PrivacySettingsRoute
import com.example.ui.navigation.ProfileRoute
import com.example.ui.navigation.RegistrationRoute
import com.example.ui.navigation.RequestsRoute
import com.example.ui.navigation.SplashRoute
import com.example.ui.screens.AddContactScreen
import com.example.ui.screens.BlockedContactsScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.ConnectionDiagnosticsScreen
import com.example.ui.screens.ContactVerificationScreen
import com.example.ui.screens.CreateContactIdScreen
import com.example.ui.screens.DiscoverPeersScreen
import com.example.ui.screens.FileTransferScreen
import com.example.ui.screens.HomeChatListScreen
import com.example.ui.screens.IncomingRequestsScreen
import com.example.ui.screens.MyContactIdScreen
import com.example.ui.screens.PrivacySettingsScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.RegistrationScreen
import com.example.ui.screens.SplashScreen

private data class TopLevelTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val route: Any,
    val testTag: String
)

@Composable
fun PrivateLinkNavHost(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val identity by viewModel.userIdentity.collectAsStateWithLifecycle()
    val identityLoaded by viewModel.identityLoaded.collectAsStateWithLifecycle()
    val approvedContacts by viewModel.approvedContacts.collectAsStateWithLifecycle()
    val allContacts by viewModel.allContacts.collectAsStateWithLifecycle()
    val incomingRequests by viewModel.incomingRequests.collectAsStateWithLifecycle()
    val outgoingRequests by viewModel.outgoingRequests.collectAsStateWithLifecycle()
    val blockedContacts by viewModel.blockedContacts.collectAsStateWithLifecycle()
    val fileTransfers by viewModel.fileTransfers.collectAsStateWithLifecycle()
    val connectionStates by viewModel.connectionStates.collectAsStateWithLifecycle()
    val discoveredLanPeers by viewModel.discoveredLanPeers.collectAsStateWithLifecycle()
    val typingPeers by viewModel.typingPeers.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val backgroundMode by viewModel.backgroundMode.collectAsStateWithLifecycle()
    val warnOnKeyChange by viewModel.warnOnKeyChange.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val offerCode by viewModel.generatedOfferCode.collectAsStateWithLifecycle()
    val answerCode by viewModel.generatedAnswerCode.collectAsStateWithLifecycle()

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val topLevelTabs = remember {
        listOf(
            TopLevelTab("Chats", AppIcons.Chat, AppIcons.Chat, HomeRoute, "nav_chats"),
            TopLevelTab("Discover", AppIcons.WifiRadar, AppIcons.WifiRadar, DiscoverRoute, "nav_discover"),
            TopLevelTab("Files", AppIcons.Folder, AppIcons.Folder, FileTransfersRoute, "nav_transfers"),
            TopLevelTab("Profile", Icons.Filled.Person, Icons.Outlined.Person, ProfileRoute, "nav_profile")
        )
    }

    val showChrome = currentDest != null && (
        currentDest.hasRoute<HomeRoute>() ||
            currentDest.hasRoute<DiscoverRoute>() ||
            currentDest.hasRoute<FileTransfersRoute>() ||
            currentDest.hasRoute<ProfileRoute>()
        )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showChrome && !useRail) {
                    NavigationBar {
                        topLevelTabs.forEach { tab ->
                            val selected = when (tab.route) {
                                HomeRoute -> currentDest?.hasRoute<HomeRoute>() == true
                                DiscoverRoute -> currentDest?.hasRoute<DiscoverRoute>() == true
                                FileTransfersRoute -> currentDest?.hasRoute<FileTransfersRoute>() == true
                                ProfileRoute -> currentDest?.hasRoute<ProfileRoute>() == true
                                else -> false
                            }
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(HomeRoute) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showChrome && useRail) {
                    NavigationRail {
                        topLevelTabs.forEach { tab ->
                            val selected = when (tab.route) {
                                HomeRoute -> currentDest?.hasRoute<HomeRoute>() == true
                                DiscoverRoute -> currentDest?.hasRoute<DiscoverRoute>() == true
                                FileTransfersRoute -> currentDest?.hasRoute<FileTransfersRoute>() == true
                                ProfileRoute -> currentDest?.hasRoute<ProfileRoute>() == true
                                else -> false
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(HomeRoute) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = SplashRoute,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<SplashRoute> {
                        SplashScreen(
                            identityLoaded = identityLoaded,
                            hasIdentity = identity != null,
                            onNavigateHome = {
                                navController.navigate(HomeRoute) {
                                    popUpTo(SplashRoute) { inclusive = true }
                                }
                            },
                            onNavigateRegistration = {
                                navController.navigate(RegistrationRoute) {
                                    popUpTo(SplashRoute) { inclusive = true }
                                }
                            }
                        )
                    }

                    composable<RegistrationRoute> {
                        RegistrationScreen(
                            onGetStarted = { navController.navigate(CreateContactIdRoute) }
                        )
                    }

                    composable<CreateContactIdRoute> {
                        CreateContactIdScreen(
                            isBusy = isBusy,
                            onCreateIdentity = { name ->
                                viewModel.createIdentity(name) {
                                    navController.navigate(HomeRoute) {
                                        popUpTo(RegistrationRoute) { inclusive = true }
                                    }
                                }
                            }
                        )
                    }

                    composable<HomeRoute> {
                        HomeChatListScreen(
                            contacts = approvedContacts,
                            connectionStates = connectionStates,
                            typingPeers = typingPeers,
                            diagnostics = diagnostics,
                            incomingRequestCount = incomingRequests.size,
                            onOpenChat = { id -> navController.navigate(ChatRoute(id)) },
                            onOpenDiscover = { navController.navigate(DiscoverRoute) },
                            onAddContact = { navController.navigate(AddContactRoute) },
                            onOpenRequests = { navController.navigate(RequestsRoute) },
                            onOpenMyId = { navController.navigate(MyContactIdRoute) }
                        )
                    }

                    composable<DiscoverRoute> {
                        DiscoverPeersScreen(
                            diagnostics = diagnostics,
                            discoveredPeers = discoveredLanPeers,
                            isBusy = isBusy,
                            generatedOfferCode = offerCode,
                            generatedAnswerCode = answerCode,
                            onRestartScan = viewModel::restartLanScan,
                            onConnectLanPeer = { peer ->
                                viewModel.connectToLanPeer(peer) { cid ->
                                    navController.navigate(ChatRoute(cid))
                                }
                            },
                            onConnectManual = viewModel::connectManualHostPort,
                            onGenerateOffer = viewModel::generateInternetOfferInvite,
                            onAcceptOffer = { code ->
                                viewModel.acceptInternetOffer(code) { _ -> }
                            },
                            onApplyAnswer = { code ->
                                viewModel.applyInternetAnswer(code) { cid ->
                                    navController.navigate(ChatRoute(cid))
                                }
                            },
                            onToast = viewModel::showMessage
                        )
                    }

                    composable<FileTransfersRoute> {
                        FileTransferScreen(
                            transfers = fileTransfers,
                            onPause = viewModel::pauseTransfer,
                            onResume = viewModel::resumeTransfer
                        )
                    }

                    composable<ProfileRoute> {
                        ProfileScreen(
                            identity = identity,
                            onUpdateDisplayName = viewModel::updateDisplayName,
                            onOpenMyId = { navController.navigate(MyContactIdRoute) },
                            onOpenBlocked = { navController.navigate(BlockedContactsRoute) },
                            onOpenTransfers = { navController.navigate(FileTransfersRoute) },
                            onOpenDiagnostics = { navController.navigate(DiagnosticsRoute) },
                            onOpenSettings = { navController.navigate(PrivacySettingsRoute) }
                        )
                    }

                    composable<MyContactIdRoute> {
                        MyContactIdScreen(
                            identity = identity,
                            diagnostics = diagnostics,
                            onBack = { navController.popBackStack() },
                            onCopied = viewModel::showMessage
                        )
                    }

                    composable<AddContactRoute> {
                        AddContactScreen(
                            isBusy = isBusy,
                            onAddContact = { id, name ->
                                viewModel.addContact(id, name) { cid ->
                                    navController.navigate(ChatRoute(cid)) {
                                        popUpTo(AddContactRoute) { inclusive = true }
                                    }
                                }
                            },
                            onOpenDiscover = { navController.navigate(DiscoverRoute) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<RequestsRoute> {
                        IncomingRequestsScreen(
                            incoming = incomingRequests,
                            outgoing = outgoingRequests,
                            allContacts = allContacts,
                            onAccept = viewModel::approveRequest,
                            onDecline = viewModel::declineRequest,
                            onBlock = viewModel::blockContact,
                            onOpenChat = { id -> navController.navigate(ChatRoute(id)) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<BlockedContactsRoute> {
                        BlockedContactsScreen(
                            blocked = blockedContacts,
                            onUnblock = viewModel::unblockContact,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<ChatRoute> { entry ->
                        val route = entry.toRoute<ChatRoute>()
                        val contact by viewModel.observeContact(route.contactId).collectAsStateWithLifecycle(null)
                        val conn by viewModel.observeConnectionState(route.contactId).collectAsStateWithLifecycle(null)
                        val verif by viewModel.observeVerification(route.contactId).collectAsStateWithLifecycle(null)
                        val messages by viewModel.observeMessages(route.contactId).collectAsStateWithLifecycle(emptyList())
                        val isPeerTyping = typingPeers.contains(route.contactId)

                        DisposableEffect(route.contactId) {
                            viewModel.setActiveChatPeer(route.contactId)
                            onDispose { viewModel.setActiveChatPeer(null) }
                        }

                        ChatScreen(
                            contactId = route.contactId,
                            contact = contact,
                            connectionState = conn,
                            verification = verif,
                            messages = messages,
                            isPeerTyping = isPeerTyping,
                            onBack = { navController.popBackStack() },
                            onSendMessage = { text, replyId, replyPreview ->
                                viewModel.sendMessage(route.contactId, text, replyId, replyPreview)
                            },
                            onTypingChanged = { typing -> viewModel.sendTyping(route.contactId, typing) },
                            onDeleteMessage = viewModel::deleteMessage,
                            onAttachFile = { uri -> viewModel.queueFileTransfer(route.contactId, uri) },
                            onOpenVerification = { navController.navigate(ContactVerificationRoute(route.contactId)) },
                            onOpenDiscover = { navController.navigate(DiscoverRoute) },
                            onBlockContact = {
                                viewModel.blockContact(route.contactId)
                                navController.popBackStack()
                            },
                            onToast = viewModel::showMessage
                        )
                    }

                    composable<ContactVerificationRoute> { entry ->
                        val route = entry.toRoute<ContactVerificationRoute>()
                        val contact by viewModel.observeContact(route.contactId).collectAsStateWithLifecycle(null)
                        val verif by viewModel.observeVerification(route.contactId).collectAsStateWithLifecycle(null)
                        ContactVerificationScreen(
                            contact = contact,
                            verification = verif,
                            onVerify = { viewModel.markVerified(route.contactId) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<DiagnosticsRoute> {
                        ConnectionDiagnosticsScreen(
                            diagnostics = diagnostics,
                            onRestartScan = viewModel::restartLanScan,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<PrivacySettingsRoute> {
                        PrivacySettingsScreen(
                            themeMode = themeMode,
                            backgroundMode = backgroundMode,
                            warnOnKeyChange = warnOnKeyChange,
                            onSetThemeMode = viewModel::setThemeMode,
                            onSetBackgroundMode = viewModel::setBackgroundMode,
                            onSetWarnOnKeyChange = viewModel::setWarnOnKeyChange,
                            onRotateIdentityKey = viewModel::rotateIdentityKey,
                            onDeleteAllData = {
                                viewModel.deleteAllData {
                                    navController.navigate(RegistrationRoute) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
