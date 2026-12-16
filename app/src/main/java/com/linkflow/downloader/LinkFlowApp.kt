package com.linkflow.downloader

import android.app.Application
import androidx.work.Configuration

class LinkFlowApp : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMaxSchedulerLimit(4)
            .build()
}
