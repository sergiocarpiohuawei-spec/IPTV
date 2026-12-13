package com.carpio.tv.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.carpio.tv.data.Channel
import com.carpio.tv.data.USER_AGENT
import com.carpio.tv.data.http

/** Envuelve ExoPlayer: canal actual, zapping dentro de la carpeta y reconexión automática. */
@OptIn(UnstableApi::class)
class PlayerController(ctx: Context, bufferSeconds: Int, val defaultAspect: Int = 0) {
    private val bufMs = bufferSeconds * 1000
    val player: ExoPlayer = ExoPlayer.Builder(ctx)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(maxOf(15000, bufMs * 2), maxOf(30000, bufMs * 4), bufMs, bufMs)
                .build()
        )
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(OkHttpDataSource.Factory(http).setUserAgent(USER_AGENT))
        )
        .build()

    var current by mutableStateOf<Channel?>(null); private set
    var status by mutableStateOf<String?>(null); private set
    private var list: List<Channel> = emptyList()
    private var retries = 0
    private val handler = Handler(Looper.getMainLooper())

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { retries = 0; status = null }
                if (state == Player.STATE_BUFFERING && status == null) status = null
            }
            override fun onPlayerError(error: PlaybackException) {
                if (retries < MAX_RETRIES) {
                    retries++
                    status = "Reconectando… ($retries/$MAX_RETRIES)"
                    handler.postDelayed({ player.prepare(); player.play() }, 2000L * retries)
                } else {
                    status = "No se puede reproducir el canal (${error.errorCodeName})"
                }
            }
        })
    }

    fun play(ch: Channel, siblings: List<Channel>) {
        list = siblings
        current = ch
        retries = 0
        status = null
        handler.removeCallbacksAndMessages(null)
        player.setMediaItem(MediaItem.fromUri(ch.url))
        player.prepare()
        player.play()
    }

    /** dir = +1 siguiente, -1 anterior, dentro de la carpeta actual. */
    fun zap(dir: Int) {
        val c = current ?: return
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == c.id }.coerceAtLeast(0)
        val n = (i + dir + list.size) % list.size
        play(list[n], list)
    }

    var muted by mutableStateOf(false); private set
    fun toggleMute() { muted = !muted; player.volume = if (muted) 0f else 1f }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        player.stop()
        current = null
        status = null
    }

    fun release() { handler.removeCallbacksAndMessages(null); player.release() }

    companion object { const val MAX_RETRIES = 5 }
}
