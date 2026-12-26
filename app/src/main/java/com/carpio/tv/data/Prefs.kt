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
    /** Mezclar el audio 5.1 a estéreo en la app (voces claras). */
    var stereoMix: Boolean
        get() = sp.getBoolean("stereoMix", true)
        set(v) = sp.edit().putBoolean("stereoMix", v).apply()
    /** Emisora de radio usada como pista de audio alternativa. */
    var radioUrl: String
        get() = sp.getString("radioUrl", null) ?: DEFAULT_RADIO
        set(v) = sp.edit().putString("radioUrl", v).apply()
    /** Retraso (ms) aplicado a la radio para cuadrarla con la imagen (uno por emisora: cada una lleva su propio retardo). */
    fun radioDelay(url: String): Int = sp.getInt("radioDelay:$url", if (url == DEFAULT_RADIO) sp.getInt("radioDelay", 0) else 0)
    fun setRadioDelay(url: String, ms: Int) = sp.edit().putInt("radioDelay:$url", ms).apply()
    /** Cuándo se descargó bien cada sección por última vez (0 = nunca). */
    fun downloadedAt(key: String): Long = sp.getLong("bajada:$key", 0)
    fun setDownloadedAt(key: String, t: Long) = sp.edit().putLong("bajada:$key", t).apply()
    companion object {
        const val DEFAULT_RADIO = "https://atres-live.ondacero.es/live/ondacero/bitrate_1.m3u8"
        /** Emisoras disponibles como audio alternativo. */
        val RADIOS = listOf(
            "Onda Cero" to DEFAULT_RADIO,
            "Radio Marca" to "https://27953.live.streamtheworld.com/RADIOMARCA_NACIONAL.mp3",
        )
        fun radioName(url: String) = RADIOS.firstOrNull { it.second == url }?.first ?: "Radio"
    }
}
