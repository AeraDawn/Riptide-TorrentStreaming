package com.example.torrentstream

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.init(this)
        Settings.init(this)
        TorrentStore.init(this)
        Library.init(this)
        TorrentEngine.init(this)
    }
}
