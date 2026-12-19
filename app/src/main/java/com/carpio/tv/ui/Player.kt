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
    /** Miniatura / vista previa: buffer mínimo para que arranque al momento. */
    var preview by mutableStateOf(false); private set
    private val effectiveBuffer get() = if (preview) PREVIEW_BUFFER else bufferSeconds
    var current by mutableStateOf<Channel?>(null); private set
    var status by mutableStateOf<String?>(null); private set
    var noVideo: String? = null; private set
    private var unsupportedVideo: String? = null
    var muted by mutableStateOf(false); private set
    val radio = RadioAudio(ctx)
    val net = NetStats()
    private var list: List<Channel> = emptyList()
    private var retries = 0
    private val handler = Handler(Looper.getMainLooper())
    /** Canal anterior (para volver con un botón). */
    private var prev: Pair<Channel, List<Channel>>? = null
    // Se crea al final: build() usa los campos de arriba
    var player: ExoPlayer by mutableStateOf(build()); private set

    private fun build(): ExoPlayer {
        val bufMs = effectiveBuffer * 1000
        // FFmpeg como decodificador de audio de respaldo: AC3, E-AC3, MP2, DTS… que muchos móviles no traen
        val renderers = playerRenderers(ctx, (ctx.applicationContext as com.carpio.tv.App).prefs.stereoMix)
        return ExoPlayer.Builder(ctx, renderers)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Arranca (y se recupera tras un corte) con 3 s y sigue cargando hasta el buffer configurado
                    .setBufferDurationsMs(
                        maxOf(START_MS, bufMs),            // mínimo que intenta mantener cargado
                        maxOf(START_MS, bufMs),            // máximo
                        minOf(START_MS, bufMs),            // para empezar a reproducir
                        minOf(START_MS, bufMs)             // para seguir tras un corte
                    )
                    .build()
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(ctx,
                OkHttpDataSource.Factory(http).setUserAgent(USER_AGENT)).setTransferListener(net)))
            .build().also { p ->
                p.volume = if (muted || radio.on) 0f else 1f
                p.addAnalyticsListener(net)
                p.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) { retries = 0; status = noVideo }
                    }
                    // Vídeo que este aparato no sabe decodificar (p. ej. MPEG-2 en muchos móviles): se avisa en vez de quedar en negro
                    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                        val vg = tracks.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_VIDEO }
                        noVideo = if (vg.isNotEmpty() && vg.none { g -> (0 until g.length).any { g.isTrackSupported(it) } }) {
                            val f = vg[0].getTrackFormat(0)
                            unsupportedVideo = (f.sampleMimeType?.substringAfter('/')?.uppercase() ?: "?") + (if (f.width > 0) " ${f.width}×${f.height}" else "")
                            "Este aparato no puede mostrar el vídeo de este canal ($unsupportedVideo). Se oye, pero la imagen sale en negro. En la tele (Fire TV) sí se ve."
                        } else { unsupportedVideo = null; null }
                        if (noVideo != null) status = noVideo
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        // Canal fijo con duplicados: probar el siguiente con el mismo nombre
                        if (backups.isNotEmpty()) {
                            val next = backups.removeAt(0)
                            backupTry++
                            status = "Probando alternativa $backupTry…"
                            handler.post { startItem(next) }
                            return
                        }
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
        if (!preview) rebuild()
    }

    /** Cambia entre miniatura (buffer mínimo) y pantalla completa (buffer configurado). */
    fun usePreview(on: Boolean) {
        if (on == preview) return
        preview = on
        if (PREVIEW_BUFFER != bufferSeconds) rebuild()
    }

    private fun rebuild() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        player = build()
        current?.let { play(it, list) }
    }

    private val backups = ArrayList<Channel>()
    private var backupTry = 0

    /** Reproduce un canal fijo: el primero de los candidatos y los demás como respaldo. */
    fun playWithBackups(candidates: List<Channel>, siblings: List<Channel>) {
        if (candidates.isEmpty()) return
        play(candidates.first(), siblings)
        backups.addAll(candidates.drop(1))
    }

    private fun startItem(ch: Channel) {
        net.reset()
        current = ch
        retries = 0
        player.setMediaItem(MediaItem.fromUri(ch.url))
        player.prepare()
        player.play()
    }

    /** Canales de la carpeta en reproducción (para el panel sobre el vídeo). */
    val channels: List<Channel> get() = list
    val hasPrevious get() = prev != null



    /** Vuelve al directo. */


    fun play(ch: Channel, siblings: List<Channel>) {
        current?.let { if (it.id != ch.id || it.url != ch.url) prev = it to list }
        backups.clear(); backupTry = 0
        list = siblings
        current = ch
        retries = 0
        status = null; noVideo = null; unsupportedVideo = null
        handler.removeCallbacksAndMessages(null)
        paused = false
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

    /** En pausa el reproductor sigue descargando: el buffer crece mientras dure la pausa. */
    var paused by mutableStateOf(false); private set
    fun togglePause() { paused = !paused; player.playWhenReady = !paused; radio.setPaused(paused) }

    fun toggleMute() { muted = !muted; player.volume = if (muted || radio.on) 0f else 1f; if (radio.on) radio.setPaused(muted) }
    /** Activa la radio como audio (silencia el canal) o vuelve al audio del canal. */
    fun useRadio(on: Boolean, url: String, delay: Int) {
        if (on) { radio.url = url; radio.start(delay) } else radio.stop()
        player.volume = if (muted || radio.on) 0f else 1f
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        player.stop()
        current = null
        status = null; noVideo = null; unsupportedVideo = null
    }

    fun release() { radio.stop(); net.release(); handler.removeCallbacksAndMessages(null); player.release() }

    /** Silencia/activa el audio sin tocar el botón de silencio (multipantalla). */
    fun setAudible(on: Boolean) { player.volume = if (on && !muted && !radio.on) 1f else 0f }

    /** Pista de audio disponible en el canal actual. */
    data class AudioTrack(val group: androidx.media3.common.TrackGroup, val index: Int, val label: String, val selected: Boolean)

    fun audioTracks(): List<AudioTrack> {
        val out = ArrayList<AudioTrack>()
        player.currentTracks.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO }.forEach { g ->
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val lang = f.language?.let { java.util.Locale(it).getDisplayLanguage(java.util.Locale("es")).replaceFirstChar { c -> c.uppercase() } }
                val codec = f.sampleMimeType?.substringAfter('/')?.uppercase()
                val parts = listOfNotNull(f.label, lang, codec, if (f.channelCount > 0) "${f.channelCount} canales" else null)
                out += AudioTrack(g.mediaTrackGroup, i, parts.joinToString(" · ").ifBlank { "Pista ${out.size + 1}" },
                    g.isTrackSelected(i))
            }
        }
        return out
    }

    fun selectAudio(t: AudioTrack) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(t.group, t.index))
            .build()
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
        } else sb.append(unsupportedVideo?.let { "Vídeo: $it — no compatible con este aparato" } ?: "Vídeo: —")
        sb.append("\n")
        if (a != null) {
            sb.append("Audio: ${codec(a.sampleMimeType)} ${a.channelCount} canales ${a.sampleRate / 1000.0} kHz")
            a.language?.let { sb.append(" · $it") }
        } else sb.append("Audio: — (sin pista de audio decodificable)")
        sb.append("\nBuffer: ${"%.1f".format(buf)} s de ${effectiveBuffer} s" + if (preview) " (miniatura)" else "")
        net.tick(current?.url)
        sb.append("\n").append(net.summary())
        if (retries > 0) sb.append(" · reconexiones: $retries")
        return sb.toString()
    }

    companion object { const val MAX_RETRIES = 5; const val PREVIEW_BUFFER = 1; const val START_MS = 10000 }
}
