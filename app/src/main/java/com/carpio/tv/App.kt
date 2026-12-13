package com.carpio.tv

import android.app.Application
import com.carpio.tv.data.AppDb
import com.carpio.tv.data.Prefs
import com.carpio.tv.data.Repo

class App : Application() {
    val db by lazy { AppDb.get(this) }
    val repo by lazy { Repo(db) }
    val prefs by lazy { Prefs(this) }
}
