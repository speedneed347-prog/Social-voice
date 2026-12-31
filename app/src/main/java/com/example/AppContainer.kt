package com.example

import android.content.Context
import com.example.data.local.PreferencesRepository
import com.example.data.local.PrivateLinkDatabase
import com.example.domain.PrivateLinkRepository
import com.example.network.RenderSignalingAdapter
import com.example.security.KeystoreVault
import com.example.security.SignalProtocolManager

/**
 * Manual dependency container (Clean Architecture / constructor injection).
 */
class AppContainer(context: Context) {
    val keystoreVault = KeystoreVault(context.applicationContext)
    val preferences = PreferencesRepository(context.applicationContext)
    val database = PrivateLinkDatabase.getInstance(context.applicationContext, keystoreVault)
    val signalManager = SignalProtocolManager(database.dao(), keystoreVault)
    val serverAdapter = RenderSignalingAdapter(
        authTokenProvider = { keystoreVault.getEncryptedValue("render_server_auth_token") }
    )
    val repository = PrivateLinkRepository(
        context = context.applicationContext,
        dao = database.dao(),
        keystoreVault = keystoreVault,
        signalManager = signalManager,
        serverAdapter = serverAdapter,
        preferences = preferences
    )
}
