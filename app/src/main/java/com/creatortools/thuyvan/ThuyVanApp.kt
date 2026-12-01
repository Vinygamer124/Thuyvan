package com.creatortools.thuyvan

import android.app.Application

class ThuyVanApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        EngineHost.init(this)
        Notifs.createChannels(this)
        Scheduler.apply(this)
    }
}
