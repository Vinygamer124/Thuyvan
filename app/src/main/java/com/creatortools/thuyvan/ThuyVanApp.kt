package com.creatortools.thuyvan

import android.app.Application
import com.creatortools.thuyvan.engine.TrainerHost

class ThuyVanApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Notifs.createChannels(this)
        TrainerHost.init(this)
        Scheduler.apply(this)
    }
}
