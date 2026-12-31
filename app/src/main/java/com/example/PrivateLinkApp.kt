package com.example

import android.app.Application
import com.example.service.PendingRetryWorker
import com.example.service.PrivateLinkForegroundService

class PrivateLinkApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        PrivateLinkForegroundService.createChannel(this)
        PendingRetryWorker.schedule(this)
    }
}
