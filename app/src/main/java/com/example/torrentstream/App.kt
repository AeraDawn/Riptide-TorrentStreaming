package com.example.torrentstream

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.init(this)
        Settings.init(this)
        TorrentStore.init(this)
        Library.init(this)
        com.example.torrentstream.sync.SyncManager.init(this)
        // Identify anything added before metadata worked without setup.
        if (Settings.current.autoMatch) Library.matchAllPending(onlyNew = true)
        TorrentEngine.init(this)
    }
}
