package io.github.dharmogata.ledgerpilot

import android.app.Application
import io.github.dharmogata.ledgerpilot.work.Notifications

open class LedgerPilotApp : Application() {
    /** Replaced by tests before any screen reads it. */
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        if (!::container.isInitialized) container = AppContainer(this)
        Notifications.createChannel(this)
        if (container.settings.remindersEnabled.value) container.scheduler.scheduleReminders()
        // Anything left in the outbox from last time (killed mid-send, phone was offline) goes out now.
        container.scheduler.syncRenewals()
    }
}
