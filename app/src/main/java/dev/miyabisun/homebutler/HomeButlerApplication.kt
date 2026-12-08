package dev.miyabisun.homebutler

import android.app.Application

class HomeButlerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidButlerNotifier.ensureChannels(this)
        BriefingSyncScheduler.syncSchedule(this)
        BriefingStreamManager.start(this)
    }
}
