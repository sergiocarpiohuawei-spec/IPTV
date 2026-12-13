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
}
