package com.example.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe Navigation Compose routes for all PrivateLink screens.
 */
@Serializable data object SplashRoute
@Serializable data object RegistrationRoute
@Serializable data object CreateContactIdRoute
@Serializable data object HomeRoute
@Serializable data object ProfileRoute
@Serializable data object MyContactIdRoute
@Serializable data object AddContactRoute
@Serializable data object RequestsRoute
@Serializable data object BlockedContactsRoute
@Serializable data class ChatRoute(val contactId: String)
@Serializable data class ContactVerificationRoute(val contactId: String)
@Serializable data object FileTransfersRoute
@Serializable data object DiagnosticsRoute
@Serializable data object PrivacySettingsRoute
