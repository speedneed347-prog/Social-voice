package com.example.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Troubleshoot
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Troubleshoot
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
import com.example.ui.navigation.AddContactRoute
import com.example.ui.navigation.BlockedContactsRoute
import com.example.ui.navigation.ChatRoute
import com.example.ui.navigation.ContactVerificationRoute
import com.example.ui.navigation.CreateContactIdRoute
import com.example.ui.navigation.DiagnosticsRoute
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
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val protocolConfig by viewModel.protocolConfig.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val backgroundMode by viewModel.backgroundMode.collectAsStateWithLifecycle()
    val warnOnKeyChange by viewModel.warnOnKeyChange.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val exportedBackupJson by viewModel.exportedBackupJson.collectAsStateWithLifecycle()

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
            TopLevelTab("Chats", Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline, HomeRoute, "nav_chats"),
            TopLevelTab("Transfers", Icons.Rounded.FolderShared, Icons.Outlined.FolderShared, FileTransfersRoute, "nav_transfers"),
            TopLevelTab("Status", Icons.Rounded.Troubleshoot, Icons.Outlined.Troubleshoot, DiagnosticsRoute, "nav_diagnostics"),
            TopLevelTab("Profile", Icons.Rounded.Person, Icons.Outlined.Person, ProfileRoute, "nav_profile")
        )
    }

    val showChrome = currentDest != null && (
        currentDest.hasRoute<HomeRoute>() ||
            currentDest.hasRoute<FileTransfersRoute>() ||
            currentDest.hasRoute<DiagnosticsRoute>() ||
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
                                FileTransfersRoute -> currentDest?.hasRoute<FileTransfersRoute>() == true
                                DiagnosticsRoute -> currentDest?.hasRoute<DiagnosticsRoute>() == true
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
                                FileTransfersRoute -> currentDest?.hasRoute<FileTransfersRoute>() == true
                                DiagnosticsRoute -> currentDest?.hasRoute<DiagnosticsRoute>() == true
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
                            diagnostics = diagnostics,
                            incomingRequestCount = incomingRequests.size,
                            onOpenChat = { id -> navController.navigate(ChatRoute(id)) },
                            onAddContact = { navController.navigate(AddContactRoute) },
                            onOpenRequests = { navController.navigate(RequestsRoute) },
                            onOpenDiagnostics = { navController.navigate(DiagnosticsRoute) },
                            onOpenMyId = { navController.navigate(MyContactIdRoute) }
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
                            onBack = { navController.popBackStack() },
                            onCopied = viewModel::showMessage
                        )
                    }

                    composable<AddContactRoute> {
                        AddContactScreen(
                            isBusy = isBusy,
                            onAddAndOpenChat = { id, name, fp ->
                                viewModel.addContact(id, name, fp) { contactId ->
                                    navController.navigate(ChatRoute(contactId)) {
                                        popUpTo(AddContactRoute) { inclusive = true }
                                    }
                                }
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<RequestsRoute> {
                        IncomingRequestsScreen(
                            incoming = incomingRequests,
                            outgoing = outgoingRequests,
                            allContacts = allContacts,
                            onAccept = { viewModel.respondToRequest(it, true) },
                            onDecline = { viewModel.respondToRequest(it, false) },
                            onBlock = { viewModel.blockContact(it) },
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
                        val rel by viewModel.observeRelationship(route.contactId).collectAsStateWithLifecycle(null)
                        val conn by viewModel.observeConnectionState(route.contactId).collectAsStateWithLifecycle(null)
                        val verif by viewModel.observeVerification(route.contactId).collectAsStateWithLifecycle(null)
                        val messages by viewModel.observeMessages(route.contactId).collectAsStateWithLifecycle(emptyList())

                        DisposableEffect(route.contactId) {
                            viewModel.setActiveChatContact(route.contactId)
                            onDispose { viewModel.setActiveChatContact(null) }
                        }

                        ChatScreen(
                            contact = contact,
                            contactId = route.contactId,
                            relationship = rel,
                            connectionState = conn,
                            verification = verif,
                            messages = messages,
                            onBack = { navController.popBackStack() },
                            onSendRequestToChat = { viewModel.sendChatRequest(route.contactId) },
                            onAcceptRequest = { viewModel.respondToRequest(route.contactId, true) },
                            onDeclineRequest = { viewModel.respondToRequest(route.contactId, false) },
                            onBlockContact = {
                                viewModel.blockContact(route.contactId)
                                navController.popBackStack()
                            },
                            onOpenVerification = { navController.navigate(ContactVerificationRoute(route.contactId)) },
                            onRetryP2p = { viewModel.initiateP2p(route.contactId) },
                            onSendMessage = { body, replyId, replyPreview ->
                                viewModel.sendMessage(route.contactId, body, replyId, replyPreview)
                            },
                            onRetryMessage = viewModel::retryMessage,
                            onDeleteMessage = viewModel::deleteMessage,
                            onAttachFile = { uri -> viewModel.queueFileTransfer(route.contactId, uri) },
                            onToast = viewModel::showMessage
                        )
                    }

                    composable<ContactVerificationRoute> { entry ->
                        val route = entry.toRoute<ContactVerificationRoute>()
                        val contact by viewModel.observeContact(route.contactId).collectAsStateWithLifecycle(null)
                        val verif by viewModel.observeVerification(route.contactId).collectAsStateWithLifecycle(null)
                        val formatted = verif?.safetyNumber?.let { viewModel.formatSafetyNumber(it) } ?: ""

                        ContactVerificationScreen(
                            contact = contact,
                            verification = verif,
                            formattedSafetyNumber = formatted,
                            onSetVerified = { viewModel.setContactVerified(route.contactId, it) },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<FileTransfersRoute> {
                        FileTransferScreen(
                            transfers = fileTransfers,
                            onPause = viewModel::pauseTransfer,
                            onResume = viewModel::resumeTransfer
                        )
                    }

                    composable<DiagnosticsRoute> {
                        ConnectionDiagnosticsScreen(
                            diagnostics = diagnostics,
                            protocolConfig = protocolConfig,
                            isBusy = isBusy,
                            onCheckHealth = viewModel::checkServerHealth,
                            onReconnect = viewModel::reconnectSignaling,
                            onSaveProtocolConfig = viewModel::saveProtocolConfig,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<PrivacySettingsRoute> {
                        PrivacySettingsScreen(
                            themeMode = themeMode,
                            backgroundMode = backgroundMode,
                            warnOnKeyChange = warnOnKeyChange,
                            exportedBackupJson = exportedBackupJson,
                            onSetThemeMode = viewModel::setThemeMode,
                            onSetBackgroundMode = viewModel::setBackgroundMode,
                            onSetWarnOnKeyChange = viewModel::setWarnOnKeyChange,
                            onRotatePreKeys = viewModel::rotatePreKeys,
                            onExportBackup = viewModel::exportBackup,
                            onClearBackupPreview = viewModel::clearExportedBackup,
                            onWipeLocalData = {
                                viewModel.wipeAllData {
                                    navController.navigate(RegistrationRoute) {
                                        popUpTo(0) { inclusive = true }
                                    }
                                }
                            },
                            onBack = { navController.popBackStack() },
                            onToast = viewModel::showMessage
                        )
                    }
                }
            }
        }
    }
}
