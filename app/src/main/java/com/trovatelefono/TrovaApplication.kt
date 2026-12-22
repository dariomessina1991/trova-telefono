package com.trovatelefono

import android.app.Application
import com.trovatelefono.service.TrackerService

class TrovaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        EventLog.init(this)
        TrackerService.createChannels(this)
    }
}
