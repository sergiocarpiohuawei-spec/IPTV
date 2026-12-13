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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.carpio.tv.data.Channel
import com.carpio.tv.data.USER_AGENT
import com.carpio.tv.data.http

/** Envuelve ExoPlayer: canal actual, zapping dentro de la carpeta, reconexión y buffer ajustable. */
@OptIn(UnstableApi::class)
class PlayerController(private val ctx: Context, bufferSeconds: Int, val defaultAspect: Int = 0) {
    var bufferSeconds by mutableIntStateOf(bufferSeconds); private set
    var current by mutableStateOf<Channel?>(null); private set
    var status by mutableStateOf<String?>(null); private set
    var muted by mutableStateOf(false); private set
    private var list: List<Channel> = emptyList()
    /** Estado de los canales de la carpeta en reproducción: id -> true (funciona) / false (caído). */
    val health = mutableStateMapOf<Long, Boolean>()
    private var checker: Thread? = null
    private var retries = 0
    private val handler = Handler(Looper.getMainLooper())
    // Se crea al final: build() usa los campos de arriba
    var player: ExoPlayer by mutableStateOf(build()); private set

    private fun build(): ExoPlayer {
        val bufMs = bufferSeconds * 1000
        // FFmpeg como decodificador de audio de respaldo: AC3, E-AC3, MP2, DTS… que muchos móviles no traen
        val renderers = DefaultRenderersFactory(ctx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)
        return ExoPlayer.Builder(ctx, renderers)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(maxOf(15000, bufMs * 2), maxOf(30000, bufMs * 4), bufMs, bufMs)
                    .build()
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(http).setUserAgent(USER_AGENT)))
            .build().also { p ->
                p.volume = if (muted) 0f else 1f
                p.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) { retries = 0; status = null }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (retries < MAX_RETRIES) {
                            retries++
                            status = "Reconectando… ($retries/$MAX_RETRIES)"
                            handler.postDelayed({ p.prepare(); p.play() }, 2000L * retries)
                        } else status = "No se puede reproducir el canal (${error.errorCodeName})"
                    }
                })
            }
    }

    /** Cambia el buffer: recrea el reproductor y vuelve a abrir el canal actual. */
    fun setBuffer(seconds: Int) {
        if (seconds == bufferSeconds) return
        bufferSeconds = seconds
        handler.removeCallbacksAndMessages(null)
        player.release()
        player = build()
        current?.let { play(it, list) }
    }

    fun play(ch: Channel, siblings: List<Channel>) {
        if (siblings.map { it.id } != list.map { it.id }) startHealthCheck(siblings)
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
        play(list[(i + dir + list.size) % list.size], list)
    }

    fun toggleMute() { muted = !muted; player.volume = if (muted) 0f else 1f }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        player.stop()
        current = null
        status = null
    }

    fun release() { handler.removeCallbacksAndMessages(null); checker?.interrupt(); player.release() }

    /** Silencia/activa el audio sin tocar el botón de silencio (multipantalla). */
    fun setAudible(on: Boolean) { player.volume = if (on && !muted) 1f else 0f }

    /** Comprueba de uno en uno (para no gastar conexiones) qué canales de la carpeta responden. */
    private fun startHealthCheck(chs: List<Channel>) {
        checker?.interrupt()
        health.clear()
        if (chs.size <= 1) return
        checker = Thread {
            val client = http.newBuilder()
                .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build()
            for (c in chs) {
                if (Thread.currentThread().isInterrupted) return@Thread
                if (c.id == current?.id) { handler.post { health[c.id] = true }; continue }
                val ok = runCatching {
                    client.newCall(okhttp3.Request.Builder().url(c.url).header("User-Agent", USER_AGENT).build())
                        .execute().use { r -> r.isSuccessful && (r.body?.byteStream()?.read() ?: -1) >= 0 }
                }.getOrDefault(false)
                handler.post { health[c.id] = ok }
            }
        }.apply { isDaemon = true; start() }
    }

    /** Texto con la información técnica del canal actual. */
    fun techInfo(): String {
        val v = player.videoFormat
        val a = player.audioFormat
        val buf = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0) / 1000.0
        fun codec(m: String?) = m?.substringAfter('/')?.uppercase() ?: "?"
        val sb = StringBuilder()
        if (v != null) {
            sb.append("Vídeo: ${v.width}×${v.height} ${codec(v.sampleMimeType)}")
            if (v.frameRate > 0) sb.append(" ${"%.0f".format(v.frameRate)} fps")
            if (v.bitrate > 0) sb.append(" · ${v.bitrate / 1000} kbps")
        } else sb.append("Vídeo: —")
        sb.append("\n")
        if (a != null) {
            sb.append("Audio: ${codec(a.sampleMimeType)} ${a.channelCount} canales ${a.sampleRate / 1000.0} kHz")
            a.language?.let { sb.append(" · $it") }
        } else sb.append("Audio: — (sin pista de audio decodificable)")
        sb.append("\nBuffer: ${"%.1f".format(buf)} s de ${bufferSeconds} s")
        return sb.toString()
    }

    companion object { const val MAX_RETRIES = 5 }
}
