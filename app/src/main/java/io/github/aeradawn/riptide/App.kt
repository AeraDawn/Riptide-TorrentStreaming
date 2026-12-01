package io.github.aeradawn.riptide

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Platform.init(this)
        CrashLog.init(this)
        Settings.init()
        TorrentStore.init()
        Library.init(this)
        io.github.aeradawn.riptide.sync.SyncManager.init()
        // Identify anything added before metadata worked without setup.
        if (Settings.current.autoMatch) Library.matchAllPending(onlyNew = true)
        TorrentEngine.init(this)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        VerboseLog.watchUiThread({ main.post(it) }) { android.os.Looper.getMainLooper().thread }
    }
}
