package com.bambusnaptap

import android.app.Application

/**
 * Process-wide singleton host for [AppContainer] so configuration changes (Dark Mode, font scale,
 * activity recreation) never split Room's [InvalidationTracker] or leak database/NFC handles.
 */
class BambuSnapTapApplication : Application() {

    val appContainer: AppContainer by lazy { AppContainer(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        appContainer.onAppStartup()
    }
}
