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
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.carpio.tv.data.Channel
import com.carpio.tv.data.USER_AGENT
import com.carpio.tv.data.playHttp

/** Datos que como mucho se guardan en memoria: un tercio de la disponible (con buffers largos en 4K la tele se quedaba sin ella). */
fun bufferBytes(parts: Int = 1): Int = (Runtime.getRuntime().maxMemory() / 3 / parts).coerceIn(12L shl 20, 144L shl 20).toInt()

val movieAudio: androidx.media3.common.AudioAttributes = androidx.media3.common.AudioAttributes.Builder()
    .setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build()

/**
 * Envuelve ExoPlayer: canal actual, zapping dentro de la carpeta, reconexión y buffer ajustable.
 * [screens] > 1: multipantalla (varios a la vez: se reparten la memoria y no se quitan el sonido entre ellos).
 */
@OptIn(UnstableApi::class)
class PlayerController(private val ctx: Context, bufferSeconds: Int, val defaultAspect: Int = 0, private val screens: Int = 1) {
    var bufferSeconds by mutableIntStateOf(bufferSeconds); private set
    /** Miniatura / vista previa: arranca al momento, con 1 s cargado. */
    var preview by mutableStateOf(false); private set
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
    /** El canal actual ha llegado a verse (para distinguir un corte de un enlace que no funciona). */
    private var everReady = false
    // Se crea al final: build() usa los campos de arriba
    var player: ExoPlayer by mutableStateOf(build()); private set

    private fun build(): ExoPlayer {
        val bufMs = bufferSeconds * 1000
        // FFmpeg como decodificador de audio de respaldo: AC3, E-AC3, MP2, DTS… que muchos móviles no traen
        val renderers = playerRenderers(ctx, (ctx.applicationContext as com.carpio.tv.App).prefs.stereoMix)
        return ExoPlayer.Builder(ctx, renderers)
            .setLoadControl(
                // Arranca (y se recupera tras un corte) con 10 s como mucho y sigue cargando hasta el buffer configurado.
                // En miniatura basta con 1 s. Es el mismo reproductor en los dos tamaños: al ampliar no se corta ni se vuelve a conectar.
                object : DefaultLoadControl(
                    androidx.media3.exoplayer.upstream.DefaultAllocator(true, androidx.media3.common.C.DEFAULT_BUFFER_SEGMENT_SIZE),
                    maxOf(START_MS, bufMs), maxOf(START_MS, bufMs),    // cargado: mínimo y máximo
                    minOf(START_MS, bufMs), minOf(START_MS, bufMs),    // para empezar y para seguir tras un corte
                    bufferBytes(screens), DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS, DEFAULT_BACK_BUFFER_DURATION_MS, DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME
                ) {
                    override fun shouldStartPlayback(p: LoadControl.Parameters) =
                        (previewNow && p.bufferedDurationUs >= PREVIEW_START_US) || super.shouldStartPlayback(p)
                }
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(ctx,
                OkHttpDataSource.Factory(playHttp).setUserAgent(USER_AGENT)).setTransferListener(net)))
            // Llamadas y otras apps con sonido: el canal se pausa solo; al quitar los auriculares, también
            .setAudioAttributes(movieAudio, screens == 1)
            .setHandleAudioBecomingNoisy(screens == 1)
            .build().also { p ->
                p.volume = if (muted || radio.on) 0f else 1f
                p.addAnalyticsListener(net)
                p.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) { retries = 0; everReady = true; status = noVideo }
                        // Un directo no termina: si "acaba" es que el servidor ha cortado (antes se quedaba congelado)
                        if (state == Player.STATE_ENDED) reconnect()
                    }
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) { paused = !playWhenReady; radio.setPaused(paused) }
                    }
                    override fun onPlaybackSuppressionReasonChanged(reason: Int) {
                        if (!paused) radio.setPaused(reason != Player.PLAYBACK_SUPPRESSION_REASON_NONE)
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
                        // (si ya se estaba viendo, antes se intenta reconectar un par de veces)
                        if (backups.isNotEmpty() && (!everReady || retries >= 2)) {
                            val next = backups.removeAt(0)
                            backupTry++
                            status = "Probando alternativa $backupTry…"
                            handler.post { startItem(next) }
                            return
                        }
                        reconnect("No se puede reproducir el canal (${error.errorCodeName})")
                    }
                })
            }
    }

    /** Vuelve a abrir el canal actual desde el directo, esperando un poco más en cada intento. */
    private fun reconnect(giveUp: String = "Se ha perdido la señal del canal") {
        if (current == null) return
        handler.removeCallbacksAndMessages(null)
        if (retries >= MAX_RETRIES) { status = giveUp; return }
        retries++
        status = "Reconectando… ($retries/$MAX_RETRIES)"
        handler.postDelayed({
            val c = current ?: return@postDelayed
            player.setMediaItem(MediaItem.fromUri(c.url)); player.prepare(); player.playWhenReady = !paused
        }, if (retries == 1) 1_000L else 2_000L * retries)
    }

    /** Vigila que no se quede cargando para siempre: si no llega nada nuevo en un rato, reconecta. */
    private val watchHandler = Handler(Looper.getMainLooper())
    private var lastBuffered = 0L
    private var stuck = 0
    private val watch = object : Runnable {
        override fun run() {
            if (current != null && !paused && player.playbackState == Player.STATE_BUFFERING) {
                val b = player.bufferedPosition
                stuck = if (b == lastBuffered) stuck + 1 else 0
                lastBuffered = b
                if (stuck >= (if (everReady) 4 else 10)) { stuck = 0; reconnect() }
            } else stuck = 0
            watchHandler.postDelayed(this, 4_000)
        }
    }
    init { watchHandler.postDelayed(watch, 4_000) }

    /** Cambia el buffer: recrea el reproductor y vuelve a abrir el canal actual. */
    fun setBuffer(seconds: Int) {
        if (seconds == bufferSeconds) return
        bufferSeconds = seconds
        rebuild()
    }

    /** Copia de [preview] para el hilo de reproducción. */
    @Volatile private var previewNow = false
    /** Cambia entre miniatura y pantalla completa, sin tocar lo que se está viendo. */
    fun usePreview(on: Boolean) {
        preview = on; previewNow = on
    }

    private fun rebuild() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        player = build()
        val b = ArrayList(backups)
        current?.let { play(it, list) }
        backups.addAll(b)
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
        retries = 0; everReady = false
        player.setMediaItem(MediaItem.fromUri(ch.url))
        player.prepare()
        player.play()
    }

    /** Canales de la carpeta en reproducción (para el panel sobre el vídeo). */
    val channels: List<Channel> get() = list
    fun play(ch: Channel, siblings: List<Channel>) {
        backups.clear(); backupTry = 0
        suspended = false
        list = siblings
        net.reset()
        current = ch
        retries = 0; everReady = false
        status = null; noVideo = null; unsupportedVideo = null
        handler.removeCallbacksAndMessages(null)
        paused = false
        player.setMediaItem(MediaItem.fromUri(ch.url))
        player.prepare()
        player.play()
        // En multipantalla solo suena la elegida (lo decide setAudible)
        if (!radio.on && screens == 1) player.volume = if (muted) 0f else 1f
    }

    /** dir = +1 siguiente, -1 anterior, dentro de la carpeta actual. */
    fun zap(dir: Int) {
        val c = current ?: return
        if (list.isEmpty()) return
        // En los fijos puede estar sonando una alternativa: se busca entonces por el nombre
        val i = list.indexOfFirst { it.id == c.id }.takeIf { it >= 0 } ?: list.indexOfFirst { it.name == c.name }.coerceAtLeast(0)
        val next = list[(i + dir + list.size) % list.size]
        // El nombre cambia al momento, pero solo se conecta al canal en el que se para (pasar rápido no abre todos)
        current = next; status = null; noVideo = null; unsupportedVideo = null
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ play(next, list) }, 300)
    }

    /** En pausa el reproductor sigue descargando: el buffer crece mientras dure la pausa. */
    var paused by mutableStateOf(false); private set
    fun togglePause() { paused = !paused; player.playWhenReady = !paused; radio.setPaused(paused) }

    fun toggleMute() { muted = !muted; player.volume = if (muted || radio.on) 0f else 1f; radio.setMuted(muted) }
    /** Activa la radio como audio (silencia el canal) o vuelve al audio del canal. */
    fun useRadio(on: Boolean, url: String, delay: Int) {
        if (on) { radio.url = url; radio.start(delay); radio.setMuted(muted) } else radio.stop()
        player.volume = if (muted || radio.on) 0f else 1f
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        player.stop()
        radio.stop()
        suspended = false
        current = null
        status = null; noVideo = null; unsupportedVideo = null
    }

    /** Tele: al salir a la pantalla de inicio se corta (libera la conexión) y al volver sigue el mismo canal. */
    private var suspended = false
    private var radioBack: Int? = null
    fun suspendPlayback() {
        if (current == null || suspended) return
        suspended = true
        radioBack = if (radio.on) radio.wanted else null
        handler.removeCallbacksAndMessages(null)
        player.stop(); radio.stop()
    }
    fun resumePlayback() {
        if (!suspended) return
        suspended = false
        val c = current ?: return
        val b = ArrayList(backups)
        play(c, list); backups.addAll(b)
        radioBack?.let { useRadio(true, radio.url, it) }
    }

    fun release() { watchHandler.removeCallbacksAndMessages(null); radio.stop(); net.release(); handler.removeCallbacksAndMessages(null); player.release() }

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
        sb.append("\nBuffer: ${"%.1f".format(buf)} s de $bufferSeconds s")
        net.tick(current?.url)
        sb.append("\n").append(net.summary())
        if (retries > 0) sb.append(" · reconexiones: $retries")
        return sb.toString()
    }

    companion object { const val MAX_RETRIES = 5; const val PREVIEW_START_US = 1_000_000L; const val START_MS = 10000 }
}
