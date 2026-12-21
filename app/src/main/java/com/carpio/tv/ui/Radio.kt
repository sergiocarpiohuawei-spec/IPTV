package com.carpio.tv.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer

/**
 * Radio en directo como pista de audio alternativa (p. ej. Onda Cero).
 * El retraso se consigue pausando (para añadir) o acelerando (para quitar),
 * así funciona con cualquier tipo de stream.
 */
class RadioAudio(private val ctx: Context) {
    var on by mutableStateOf(false); private set
    var delayMs by mutableIntStateOf(0); private set
    var url = ""
    /** Desfase pedido (el aplicado puede tardar un momento o quedar limitado por la emisora). */
    var wanted = 0; private set
    private val h = Handler(Looper.getMainLooper())
    private var p: ExoPlayer? = null

    private fun create() = ExoPlayer.Builder(ctx)
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 180_000, 1_000, 2_000).build())
        .build()

    fun start(delay: Int) {
        stop()
        val pl = create().also { p = it }
        pl.volume = if (muted) 0f else 1f
        // Si la emisora se corta, se vuelve a conectar sola con el mismo desfase
        pl.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) = again()
            override fun onPlaybackStateChanged(state: Int) { if (state == androidx.media3.common.Player.STATE_ENDED) again() }
            private fun again() { val d = wanted; h.removeCallbacksAndMessages(null); h.postDelayed({ if (p === pl) start(d) }, 3_000) }
        })
        pl.setMediaItem(MediaItem.Builder().setUri(url).setLiveConfiguration(
            // Sin ajuste automático de velocidad: si no, ExoPlayer deshace el retraso.
            MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build()).build())
        pl.prepare(); pl.playWhenReady = true
        on = true; delayMs = 0; wanted = delay
        // espera a que cargue la ventana antes de desplazarse
        h.postDelayed({ shift(delay) }, 1_500)
    }

    /** Fija el desfase en ms (positivo = radio más tarde, negativo = más pronto). */
    fun setDelay(ms: Int) { wanted = ms; shift(ms - delayMs) }

    private fun shift(d: Int) {
        val pl = p ?: return
        if (d == 0) return
        h.removeCallbacksAndMessages(null); pl.playWhenReady = true
        if (pl.isCurrentMediaItemSeekable && pl.duration > 0) {
            // HLS en directo: moverse dentro de la ventana de la emisora
            val target = (pl.currentPosition - d).coerceIn(0, maxOf(0, pl.duration - 2_000))
            delayMs += (pl.currentPosition - target).toInt()
            pl.seekTo(target)
        } else if (d > 0) {
            pl.playWhenReady = false
            h.postDelayed({ pl.playWhenReady = true }, d.toLong())
            delayMs += d
        }
    }

    private var muted = false
    /** Silencia sin pausar: así no se pierde la sincronía con la imagen. */
    fun setMuted(m: Boolean) { muted = m; p?.volume = if (m) 0f else 1f }

    fun setPaused(paused: Boolean) { if (paused) { h.removeCallbacksAndMessages(null); p?.playWhenReady = false } else p?.playWhenReady = true }

    fun stop() { h.removeCallbacksAndMessages(null); p?.release(); p = null; on = false }
}
