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
    private val h = Handler(Looper.getMainLooper())
    private var p: ExoPlayer? = null

    private fun create() = ExoPlayer.Builder(ctx)
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 180_000, 1_000, 2_000).build())
        .build()

    fun start(delay: Int) {
        stop()
        val pl = create().also { p = it }
        pl.setMediaItem(MediaItem.Builder().setUri(url).setLiveConfiguration(
            // Sin ajuste automático de velocidad: si no, ExoPlayer deshace el retraso.
            MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build()).build())
        pl.prepare(); pl.playWhenReady = true
        on = true; delayMs = 0
        shift(delay)
    }

    /** Cambia el retraso en [d] ms (positivo = la radio suena más tarde). */
    fun shift(d: Int) {
        val pl = p ?: return
        if (d == 0) return
        h.removeCallbacksAndMessages(null)
        pl.playbackParameters = PlaybackParameters.DEFAULT; pl.playWhenReady = true
        if (d > 0) {
            pl.playWhenReady = false
            h.postDelayed({ pl.playWhenReady = true }, d.toLong())
        } else {
            val catchUp = minOf(-d, delayMs)  // no se puede ir por delante del directo
            if (catchUp <= 0) return
            pl.playbackParameters = PlaybackParameters(2f)
            h.postDelayed({ pl.playbackParameters = PlaybackParameters.DEFAULT }, catchUp.toLong())
            delayMs -= catchUp; return
        }
        delayMs += d
    }

    fun setPaused(paused: Boolean) { if (paused) { h.removeCallbacksAndMessages(null); p?.playWhenReady = false } else p?.playWhenReady = true }

    fun stop() { h.removeCallbacksAndMessages(null); p?.release(); p = null; on = false }
}
