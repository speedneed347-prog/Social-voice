package com.example

import android.content.Context
import com.example.data.local.PreferencesRepository
import com.example.data.local.PrivateLinkDatabase
import com.example.domain.PrivateLinkRepository
import com.example.security.E2eeCryptoManager
import com.example.security.KeystoreVault

/**
 * Manual dependency container for 100% serverless peer-to-peer PrivateLink.
 */
class AppContainer(context: Context) {
    val keystoreVault = KeystoreVault(context.applicationContext)
    val preferences = PreferencesRepository(context.applicationContext)
    val database = PrivateLinkDatabase.getInstance(context.applicationContext)
    val e2eeManager = E2eeCryptoManager(database.dao(), keystoreVault)
    val repository = PrivateLinkRepository(
        context = context.applicationContext,
        dao = database.dao(),
        keystoreVault = keystoreVault,
        e2eeManager = e2eeManager,
        preferences = preferences
    )
}
