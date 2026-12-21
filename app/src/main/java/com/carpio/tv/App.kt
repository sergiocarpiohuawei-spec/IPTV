package com.carpio.tv

import android.app.Application
import com.carpio.tv.data.AppDb
import com.carpio.tv.data.Prefs
import com.carpio.tv.data.Repo

class App : Application() {
    val db by lazy { AppDb.get(this) }
    val repo by lazy { Repo(db, cacheDir) }
    val prefs by lazy { Prefs(this) }
    /** true en Fire TV / Android TV */
    val isTv by lazy {
        getSystemService(android.app.UiModeManager::class.java).currentModeType ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    }
}
