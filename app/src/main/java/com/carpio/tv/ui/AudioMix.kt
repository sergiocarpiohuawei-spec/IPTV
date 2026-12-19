package com.carpio.tv.ui

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * Audio 5.1/7.1 mezclado a estéreo por la app, con el canal central (las voces) bien presente.
 * Algunos dispositivos hacen mal esa mezcla y se oye la música pero no los diálogos.
 */
@OptIn(UnstableApi::class)
fun playerRenderers(ctx: Context, stereo: Boolean): DefaultRenderersFactory {
    val base = object : DefaultRenderersFactory(ctx) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? {
            if (!stereo) return super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
            return DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                // Sin envío directo del 5.1 a la tele/barra: así se decodifica aquí y se puede mezclar
                .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                .setAudioProcessors(arrayOf(stereoMixer()))
                .build()
        }
    }
    return base.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER).setEnableDecoderFallback(true)
}

@OptIn(UnstableApi::class)
private fun stereoMixer() = ChannelMixingAudioProcessor().apply {
    // Coeficientes por canal de entrada: (izquierda, derecha). Orden de canales estándar de Android.
    val m = 0.6f; val c = 0.6f; val s = 0.35f
    val layouts = mapOf(
        1 to listOf(1f to 1f),
        2 to listOf(1f to 0f, 0f to 1f),
        3 to listOf(m to 0f, 0f to m, c to c),                                   // FL FR FC
        4 to listOf(m to 0f, 0f to m, s to 0f, 0f to s),                         // FL FR BL BR
        5 to listOf(m to 0f, 0f to m, c to c, s to 0f, 0f to s),                 // FL FR FC BL BR
        6 to listOf(m to 0f, 0f to m, c to c, 0f to 0f, s to 0f, 0f to s),       // FL FR FC LFE BL BR
        7 to listOf(m to 0f, 0f to m, c to c, 0f to 0f, s to s, s to 0f, 0f to s), // FL FR FC LFE BC SL SR
        8 to listOf(m to 0f, 0f to m, c to c, 0f to 0f, s to 0f, 0f to s, s to 0f, 0f to s), // FL FR FC LFE BL BR SL SR
    )
    layouts.forEach { (n, rows) ->
        putChannelMixingMatrix(ChannelMixingMatrix(n, 2, rows.flatMap { listOf(it.first, it.second) }.toFloatArray()))
    }
}

/** Abre el enlace en VLC (o en otro reproductor instalado): para vídeos que el móvil no sabe decodificar, como MPEG-2. */
fun openInVlc(ctx: Context, url: String, title: String) {
    val uri = android.net.Uri.parse(url)
    fun intent() = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "video/*")
        .putExtra("title", title).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    try { ctx.startActivity(intent().setPackage("org.videolan.vlc")); return } catch (_: Exception) {}
    try { ctx.startActivity(android.content.Intent.createChooser(intent(), "Abrir con…").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
    android.widget.Toast.makeText(ctx, "Instala VLC desde Google Play para ver este canal", android.widget.Toast.LENGTH_LONG).show()
    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=org.videolan.vlc")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
