package com.carpio.tv.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeUnit

const val RECEIVER_PORT = 8765
private const val NSD_TYPE = "_carpiotv._tcp."
private const val MAX_BODY = 32 * 1024 * 1024

/** Destino al que enviar: un CarpioTV receptor (Fire TV) o un reproductor DLNA (TV LG, Kodi…). */
sealed class CastTarget(val name: String, val key: String) {
    class Carpio(name: String, val host: String, val port: Int) : CastTarget(name, "c:$host:$port")
    class Dlna(name: String, val controlUrl: String) : CastTarget(name, "d:$controlUrl")
}

private val castHttp = http.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

// ---------- Receptor (Fire TV) ----------

/**
 * Servidor HTTP mínimo: POST /play {"url","name"}  ·  POST /stop  ·  POST /lists
 * [onlyLists]: móvil o tablet esperando listas; no acepta que le manden canales.
 */
class ReceiverServer(private val ctx: Context, private val onlyLists: Boolean = false, private val onCommand: (String, String) -> Unit) {
    private var server: ServerSocket? = null
    private var reg: NsdManager.RegistrationListener? = null
    private val main = Handler(Looper.getMainLooper())

    fun start() {
        val ss = ServerSocket(RECEIVER_PORT).also { server = it }
        Thread {
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                runCatching {
                    s.soTimeout = 15000
                    // Se lee en bytes: Content-Length cuenta bytes, y con tildes/ñ (UTF-8) no coincide con los caracteres
                    val inp = java.io.BufferedInputStream(s.getInputStream())
                    fun line(): String? {
                        val b = java.io.ByteArrayOutputStream()
                        while (true) {
                            val c = inp.read()
                            if (c < 0) return if (b.size() == 0) null else b.toString("UTF-8")
                            if (c == '\n'.code) return b.toString("UTF-8").trimEnd('\r')
                            b.write(c)
                        }
                    }
                    val first = line() ?: ""
                    var len = 0
                    while (true) {
                        val l = line() ?: break
                        if (l.isEmpty()) break
                        if (l.startsWith("Content-Length:", true)) len = l.substringAfter(':').trim().toInt()
                        if (len !in 0..MAX_BODY) error("petición demasiado grande")
                    }
                    val bytes = ByteArray(len).also { var r = 0; while (r < len) { val n = inp.read(it, r, len - r); if (n < 0) break; r += n } }
                    val body = String(bytes, Charsets.UTF_8)
                    val path = first.split(" ").getOrNull(1) ?: ""
                    val ok = !onlyLists || path.startsWith("/lists")
                    if (ok) when {
                        path.startsWith("/play") -> body.let { b -> main.post { onCommand("play", b) } }
                        path.startsWith("/lists") -> body.let { b -> main.post { onCommand("lists", b) } }
                        path.startsWith("/stop") -> main.post { onCommand("stop", "") }
                    }
                    s.getOutputStream().write("HTTP/1.1 ${if (ok) "200 OK" else "404 Not Found"}\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray())
                }
                runCatching { s.close() }
            }
        }.start()
        val nsd = ctx.getSystemService(NsdManager::class.java)
        val info = NsdServiceInfo().apply {
            serviceName = "CarpioTV ${Build.MODEL}"; serviceType = NSD_TYPE; port = RECEIVER_PORT
        }
        reg = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg) }
    }

    fun stop() {
        runCatching { server?.close() }
        reg?.let { runCatching { ctx.getSystemService(NsdManager::class.java).unregisterService(it) } }
        reg = null
    }
}

/** IP local en la wifi, para mostrarla en el receptor. */
fun localIp(ctx: Context): String? = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
        .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }?.hostAddress
}.getOrNull()

// ---------- Búsqueda de destinos ----------

/** Busca receptores CarpioTV (mDNS) y reproductores DLNA (SSDP). Llama a onFound por cada uno. */
class CastDiscovery(private val ctx: Context, private val onFound: (CastTarget) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val nsd = ctx.getSystemService(NsdManager::class.java)
    private var disc: NsdManager.DiscoveryListener? = null
    @Volatile private var running = false

    fun start() {
        running = true
        disc = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) = resolve(s, 0)
            private fun resolve(s: NsdServiceInfo, n: Int) {
                runCatching {
                    nsd.resolveService(s, object : NsdManager.ResolveListener {
                        // Android resuelve de una en una: con varias teles a la vez hay que repetir
                        override fun onResolveFailed(i: NsdServiceInfo, e: Int) { if (running && n < 5) main.postDelayed({ resolve(s, n + 1) }, 600) }
                        override fun onServiceResolved(i: NsdServiceInfo) {
                            val h = i.host?.hostAddress ?: return
                            main.post { onFound(CastTarget.Carpio(i.serviceName, h, i.port)) }
                        }
                    })
                }
            }
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        runCatching { nsd.discoverServices(NSD_TYPE, NsdManager.PROTOCOL_DNS_SD, disc) }
        Thread { ssdp() }.start()
    }

    private fun ssdp() {
        val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wifi.createMulticastLock("carpiotv").apply { setReferenceCounted(false); acquire() }
        val seen = HashSet<String>()
        try {
            MulticastSocket().use { sock ->
                sock.soTimeout = 1500
                val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                    "ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n").toByteArray()
                val grp = InetAddress.getByName("239.255.255.250")
                val end = System.currentTimeMillis() + 8000
                var nextSend = 0L
                val buf = ByteArray(4096)
                while (running && System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() > nextSend) {
                        sock.send(DatagramPacket(msg, msg.size, grp, 1900)); nextSend = System.currentTimeMillis() + 2500
                    }
                    val p = DatagramPacket(buf, buf.size)
                    try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val txt = String(p.data, 0, p.length)
                    val loc = txt.lines().firstOrNull { it.startsWith("LOCATION:", true) }
                        ?.substringAfter(':')?.trim() ?: continue
                    if (!seen.add(loc)) continue
                    Thread { describe(loc)?.let { t -> main.post { onFound(t) } } }.start()
                }
            }
        } catch (_: Exception) {
        } finally { lock.release() }
    }

    /** Lee la descripción del dispositivo y saca nombre + URL de control de AVTransport. */
    private fun describe(loc: String): CastTarget? = runCatching {
        val xml = castHttp.newCall(Request.Builder().url(loc).build()).execute().use { it.body!!.string() }
        val name = Regex("<friendlyName>(.*?)</friendlyName>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim() ?: "TV"
        val svc = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
            .map { it.groupValues[1] }.firstOrNull { it.contains("AVTransport") } ?: return null
        val ctrl = Regex("<controlURL>(.*?)</controlURL>").find(svc)?.groupValues?.get(1)?.trim() ?: return null
        val base = Regex("<URLBase>(.*?)</URLBase>").find(xml)?.groupValues?.get(1)?.trim() ?: loc
        CastTarget.Dlna(name, URL(URL(base), ctrl).toString())
    }.getOrNull()

    fun stop() {
        running = false
        disc?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        disc = null
    }
}

// ---------- Envío ----------

/** Destino al que se ha enviado lo que se está viendo (para poder desconectar). */
val activeCast = androidx.compose.runtime.mutableStateOf<CastTarget?>(null)

/** Para la reproducción en la TV. */
suspend fun castStop(t: CastTarget) = withContext(Dispatchers.IO) {
    when (t) {
        is CastTarget.Carpio -> castHttp.newCall(Request.Builder().url("http://${t.host}:${t.port}/stop")
            .post(ByteArray(0).toRequestBody(null)).build()).execute().close()
        is CastTarget.Dlna -> soap(t.controlUrl, "Stop", "")
    }
}

suspend fun castTo(t: CastTarget, url: String, name: String, extra: JSONObject? = null) = withContext(Dispatchers.IO) {
    when (t) {
        is CastTarget.Carpio -> {
            // extra: datos de peli/episodio (vod, carátula, posición) para que la tele lo abra en su reproductor de pelis
            val body = (extra ?: JSONObject()).put("url", url).put("name", name).toString()
                .toRequestBody("application/json".toMediaType())
            castHttp.newCall(Request.Builder().url("http://${t.host}:${t.port}/play").post(body).build())
                .execute().use { if (!it.isSuccessful) error("HTTP ${it.code}") }
        }
        is CastTarget.Dlna -> {
            val mime = when {
                url.contains(".m3u8") -> "application/vnd.apple.mpegurl"
                url.contains(".mp4") -> "video/mp4"
                url.contains(".mkv") -> "video/x-matroska"
                else -> "video/mp2t"
            }
            val didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
                "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
                "<item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${esc(name)}</dc:title>" +
                "<upnp:class>object.item.videoItem</upnp:class>" +
                "<res protocolInfo=\"http-get:*:$mime:*\">${esc(url)}</res></item></DIDL-Lite>"
            soap(t.controlUrl, "Stop", "")
            soap(t.controlUrl, "SetAVTransportURI",
                "<CurrentURI>${esc(url)}</CurrentURI><CurrentURIMetaData>${esc(didl)}</CurrentURIMetaData>", check = true)
            soap(t.controlUrl, "Play", "<Speed>1</Speed>", check = true)
        }
    }
}

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun soap(ctrl: String, action: String, args: String, check: Boolean = false) {
    val ns = "urn:schemas-upnp-org:service:AVTransport:1"
    val env = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
        "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"$ns\">" +
        "<InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"
    val req = Request.Builder().url(ctrl)
        .header("SOAPACTION", "\"$ns#$action\"")
        .post(env.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType())).build()
    castHttp.newCall(req).execute().use { if (check && !it.isSuccessful) error("La TV respondió ${it.code} a $action") }
}

/** Lo que acompaña a las listas al pasarlas de un aparato a otro. */
data class ListsCount(val lists: Int, val favs: Int, val pins: Int) {
    /** ", con 3 favoritas y 5 canales fijos" (solo lo que haya). */
    val extras: String get() = listOfNotNull(
        if (favs > 0) "$favs " + (if (favs == 1) "favorita" else "favoritas") else null,
        if (pins > 0) "$pins " + (if (pins == 1) "canal fijo" else "canales fijos") else null,
    ).let { if (it.isEmpty()) "" else it.joinToString(" y ", ", con ") }
}

/** Envía todas las listas (con sus credenciales) a un CarpioTV receptor de la misma wifi. */
suspend fun sendLists(t: CastTarget.Carpio, lists: List<Playlist>, db: AppDb): ListsCount = withContext(Dispatchers.IO) {
    val arr = org.json.JSONArray()
    var nFav = 0; var nPin = 0
    lists.forEach { p ->
        // Con cada lista van sus pelis y series favoritas y sus canales fijos
        val favs = org.json.JSONArray()
        db.favs().allOnce(p.id).forEach { f ->
            favs.put(JSONObject().put("kind", f.kind).put("name", f.name).put("poster", f.poster ?: "").put("url", f.url)
                .put("series", f.series).put("year", f.year).put("category", f.category).put("added", f.added)); nFav++
        }
        val pins = org.json.JSONArray()
        db.pinned().allOnce(p.id).forEach { pins.put(JSONObject().put("name", it.name).put("group", it.groupName)); nPin++ }
        arr.put(JSONObject().put("name", p.name).put("type", p.type).put("url", p.url).put("server", p.server)
            .put("username", p.username).put("password", p.password).put("streamFormat", p.streamFormat).put("favs", favs).put("pins", pins))
    }
    castHttp.newCall(Request.Builder().url("http://${t.host}:${t.port}/lists")
        .post(arr.toString().toRequestBody("application/json".toMediaType())).build())
        .execute().use { if (!it.isSuccessful) error("HTTP ${it.code}") }
    ListsCount(lists.size, nFav, nPin)
}

/** Guarda las listas recibidas (con sus favoritas y canales fijos), sin duplicar. Devuelve lo que se ha añadido. */
suspend fun importLists(db: AppDb, json: String): ListsCount {
    val arr = org.json.JSONArray(json)
    val existing = db.playlists().allOnce()
    var n = 0; var nf = 0; var np = 0
    for (i in 0 until arr.length()) {
        val j = arr.getJSONObject(i)
        val p = Playlist(
            name = j.getString("name"), type = j.getString("type"), url = j.optString("url"),
            server = j.optString("server"), username = j.optString("username"),
            password = j.optString("password"), streamFormat = j.optString("streamFormat", "ts")
        )
        val same = existing.firstOrNull { it.type == p.type && it.url == p.url && it.server == p.server && it.username == p.username }
        val pid = same?.id ?: db.playlists().insert(p).also { n++ }
        j.optJSONArray("favs")?.let { fa ->
            for (k in 0 until fa.length()) {
                val f = fa.getJSONObject(k)
                db.favs().put(Fav(pid, f.getString("kind"), f.getString("name"), f.optString("poster").ifBlank { null }, f.getString("url"),
                    f.optString("series"), f.optString("year"), f.optString("category"), f.optLong("added", System.currentTimeMillis())))
                nf++
            }
        }
        // Los fijos que ya estén se dejan como están; los nuevos van detrás, en el mismo orden
        j.optJSONArray("pins")?.let { pa ->
            val have = db.pinned().allOnce(pid).map { it.name }.toMutableSet()
            for (k in 0 until pa.length()) {
                val c = pa.getJSONObject(k); val name = c.getString("name")
                if (!have.add(name)) continue
                db.pinned().insert(Pinned(playlistId = pid, name = name, groupName = c.optString("group"), pos = db.pinned().nextPos(pid)))
                np++
            }
        }
    }
    return ListsCount(n, nf, np)
}
