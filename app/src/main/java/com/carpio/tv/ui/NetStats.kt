package com.carpio.tv.ui

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Estado de la conexión: velocidad de descarga, latencia (conexión TCP), errores y frames perdidos. */
@OptIn(UnstableApi::class)
class NetStats : TransferListener, AnalyticsListener {
    private val bytes = AtomicLong()
    private var lastBytes = 0L
    private var lastT = System.currentTimeMillis()
    var speedKbps = 0L; private set
    @Volatile var pingMs: Long? = null; private set
    @Volatile var pingFails = 0; private set
    @Volatile var pingTotal = 0; private set
    @Volatile var loadErrors = 0; private set
    @Volatile var droppedFrames = 0L; private set
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastPingAt = 0L

    fun reset() { loadErrors = 0; droppedFrames = 0; pingFails = 0; pingTotal = 0; pingMs = null }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, n: Int) { if (isNetwork) bytes.addAndGet(n.toLong()) }
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}

    override fun onLoadError(t: AnalyticsListener.EventTime, l: LoadEventInfo, m: MediaLoadData, e: IOException, cancelled: Boolean) { loadErrors++ }
    override fun onDroppedVideoFrames(t: AnalyticsListener.EventTime, count: Int, elapsedMs: Long) { droppedFrames += count }

    /** Llamar cada ~1 s: actualiza la velocidad y lanza un "ping" cada 5 s. */
    fun tick(url: String?) {
        val now = System.currentTimeMillis()
        val b = bytes.get()
        val dt = now - lastT
        if (dt > 0) speedKbps = (b - lastBytes) * 8 / dt  // bits/ms = kbit/s
        lastBytes = b; lastT = now
        if (url != null && now - lastPingAt > 5_000) { lastPingAt = now; runCatching { exec.execute { ping(url) } } }
    }

    private fun ping(url: String) {
        val u = runCatching { URI(url) }.getOrNull() ?: return
        val host = u.host ?: return
        val port = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
        val t0 = System.nanoTime()
        pingTotal++
        try { Socket().use { it.connect(InetSocketAddress(host, port), 3_000) }; pingMs = (System.nanoTime() - t0) / 1_000_000 }
        catch (_: Exception) { pingFails++; pingMs = null }
    }

    fun summary(): String {
        val sp = if (speedKbps >= 1000) "%.1f Mbps".format(speedKbps / 1000.0) else "$speedKbps kbps"
        val pg = pingMs?.let { "$it ms" } ?: "—"
        val lost = if (pingTotal > 0) " · fallos ${pingFails * 100 / pingTotal}%" else ""
        return "Red: ↓ $sp · ping $pg$lost\nErrores de descarga: $loadErrors · frames perdidos: $droppedFrames"
    }

    fun release() = exec.shutdownNow()
}
