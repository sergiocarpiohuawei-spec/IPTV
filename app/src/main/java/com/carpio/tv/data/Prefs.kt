package com.carpio.tv.data

import android.content.Context

class Prefs(c: Context) {
    private val sp = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE)
    /** Segundos de buffer antes de empezar/continuar la reproducción. */
    var bufferSeconds: Int
        get() = sp.getInt("buffer", 3)
        set(v) = sp.edit().putInt("buffer", v).apply()
    /** 0 = Ajustar, 1 = Rellenar, 2 = Zoom */
    var aspectMode: Int
        get() = sp.getInt("aspect", 0)
        set(v) = sp.edit().putInt("aspect", v).apply()
    /** Emisora de radio usada como pista de audio alternativa. */
    var radioUrl: String
        get() = sp.getString("radioUrl", null) ?: DEFAULT_RADIO
        set(v) = sp.edit().putString("radioUrl", v).apply()
    /** Retraso (ms) aplicado a la radio para cuadrarla con la imagen. */
    var radioDelayMs: Int
        get() = sp.getInt("radioDelay", 0)
        set(v) = sp.edit().putInt("radioDelay", v).apply()
    companion object { const val DEFAULT_RADIO = "https://livefastly-webs.ondacero.es/ondacero-live/audio/master.m3u8" }
}
