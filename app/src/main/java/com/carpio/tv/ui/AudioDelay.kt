package com.carpio.tv.ui

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * Desplaza el audio respecto al vídeo: insertar silencio = audio más tarde,
 * descartar audio = audio antes. El vídeo se sincroniza con el reloj del audio.
 */
@UnstableApi
class AudioDelayProcessor : BaseAudioProcessor() {
    private var pendingMs = 0
    private var frameBytes = 0
    private var rate = 0

    @Synchronized fun shift(deltaMs: Int) { pendingMs += deltaMs }

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT && f.encoding != C.ENCODING_PCM_FLOAT)
            return AudioProcessor.AudioFormat.NOT_SET  // formato no soportado: se deja pasar sin tocar
        frameBytes = f.bytesPerFrame; rate = f.sampleRate
        return f
    }

    override fun queueInput(input: ByteBuffer) {
        val p: Int
        synchronized(this) { p = pendingMs; pendingMs = 0 }
        var silence = 0
        if (p > 0) silence = (p.toLong() * rate / 1000).toInt() * frameBytes
        if (p < 0) {
            val want = ((-p).toLong() * rate / 1000).toInt() * frameBytes
            val avail = input.remaining() - input.remaining() % frameBytes
            val drop = minOf(want, avail)
            input.position(input.position() + drop)
            val leftMs = ((want - drop) / frameBytes * 1000L / maxOf(rate, 1)).toInt()
            if (leftMs > 0) synchronized(this) { pendingMs -= leftMs }
        }
        val out = replaceOutputBuffer(silence + input.remaining())
        if (silence > 0) out.put(ByteArray(silence))
        out.put(input)
        out.flip()
    }
}
