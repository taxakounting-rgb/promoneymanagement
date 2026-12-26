package com.promoney.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.promoney.app.data.sync.SyncWorker
import com.promoney.app.notifications.Notifier
import com.promoney.app.notifications.ReminderWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class ProMoneyApplication : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // Off the main thread: WorkManager's first use opens its database, which would delay the first frame.
        Thread({
            Notifier.createChannels(this)
            SyncWorker.schedulePeriodic(this)
            ReminderWorker.scheduleDaily(this)
        }, "promoney-startup").start()
    }
}
