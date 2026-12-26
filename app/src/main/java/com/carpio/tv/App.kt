package com.carpio.tv

import android.app.Application
import com.carpio.tv.data.AppDb
import androidx.room.InvalidationTracker
import com.carpio.tv.data.Playlist
import com.carpio.tv.data.Prefs
import com.carpio.tv.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class App : Application() {
    val db by lazy { AppDb.get(this) }
    val repo by lazy { Repo(db, cacheDir) }
    /** Listas siempre a mano: la pantalla principal las enseña al instante aunque se estén guardando canales. */
    val lists: StateFlow<List<Playlist>?> by lazy { db.playlists().all().stateIn(scope, SharingStarted.Eagerly, null) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        lists
        // Vigila siempre todas las tablas. Si no, cada pantalla lo prepara al abrirse y para eso
        // tiene que esperar a que termine de guardarse la lista (varios segundos en aparatos lentos)
        scope.launch {
            db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(
                arrayOf("Playlist", "Channel", "Pinned", "Vod", "Progress", "Download", "Fav")) {
                override fun onInvalidated(tables: Set<String>) {}
            })
        }
    }
    val prefs by lazy { Prefs(this) }
    /** true en Fire TV / Android TV */
    val isTv by lazy {
        getSystemService(android.app.UiModeManager::class.java).currentModeType ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    }
}
