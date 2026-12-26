package com.carpio.tv.data

import androidx.room.withTransaction
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

const val USER_AGENT = "CarpioTV/0.1"

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

/** Para reproducir: si el servidor deja de enviar, se detecta antes y se reconecta. */
val playHttp: OkHttpClient = http.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()

/** Programa de la guía (horas en segundos). */
data class Program(val start: Long, val stop: Long, val title: String)

data class AccountInfo(
    val status: String, val expDate: Long, val maxConnections: String,
    val activeConnections: String, val created: Long, val isTrial: Boolean
)

private const val FRESH_MS = 24 * 3_600_000L

class Repo(private val db: AppDb, private val cacheDir: File, private val prefs: Prefs) {

    /** Si es una URL M3U de un servidor Xtream (get.php?username=..&password=..) devuelve servidor/usuario/clave. */
    fun detectXtream(url: String): Triple<String, String, String>? = runCatching {
        val u = Uri.parse(url.trim())
        val user = u.getQueryParameter("username") ?: return null
        val pass = u.getQueryParameter("password") ?: return null
        val port = if (u.port > 0) ":${u.port}" else ""
        Triple("${u.scheme}://${u.host}$port", user, pass)
    }.getOrNull()

    private fun base(p: Playlist) = p.server.trim().trimEnd('/').let {
        if (it.startsWith("http")) it else "http://$it"
    }

    /**
     * Petición cancelable: si se sale de la pantalla se corta la descarga (antes seguía ocupando la conexión de la cuenta).
     * [block] se ejecuta en el hilo de red.
     */
    private suspend fun <T> fetch(url: String, client: OkHttpClient = http, block: (Response) -> T): T =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { cont.resumeWith(Result.failure(e)) }
                override fun onResponse(call: Call, response: Response) {
                    cont.resumeWith(runCatching { response.use { if (!it.isSuccessful) error("HTTP ${it.code}"); block(it) } })
                }
            })
        }

    private suspend fun getText(url: String, client: OkHttpClient = http): String = fetch(url, client) { it.body!!.string() }

    /** Repite [block] hasta [times] veces, esperando cada vez un poco más. La cancelación no se reintenta. */
    private suspend fun <T> retrying(times: Int, onAttempt: (Int) -> Unit = {}, wait: (Int) -> Long, block: suspend () -> T): T {
        var last: Throwable? = null
        for (n in 1..times) {
            onAttempt(n)
            try { return block() }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { last = e; if (n < times) delay(wait(n)) }
        }
        throw last!!
    }

    /** Clave de una sección de la lista. Cambia si se editan sus datos; no guarda ni usuario ni contraseña a la vista. */
    private fun freshKey(p: Playlist, what: String) = "$what:${p.id}:" + Integer.toHexString(
        listOf(p.type, p.url, p.server, p.username, p.password, p.streamFormat).joinToString("|").hashCode())
    /** Se usa lo guardado durante un día; el botón Actualizar baja la lista en cualquier momento. */
    private fun isFresh(key: String) = System.currentTimeMillis() - prefs.downloadedAt(key) in 0 until FRESH_MS
    private fun markFresh(key: String) = prefs.setDownloadedAt(key, System.currentTimeMillis())

    private suspend fun channelSync(pid: Long): Sync<Channel> = db.channels().let { d ->
        Sync(d.places(pid).associate { it.id to it.idx }, { it.id }, { c, i -> c.copy(idx = i) }, d::byIds, d::put, d::deleteIds) }
    private suspend fun vodSync(pid: Long, vararg kinds: String): Sync<Vod> = db.vod().let { d ->
        Sync(d.places(pid, kinds.toList()).associate { it.id to it.idx }, { it.id }, { v, i -> v.copy(idx = i) }, d::byIds, d::put, d::deleteIds) }

    /**
     * Identificador fijo a partir del enlace: al actualizar la lista cada canal conserva el suyo,
     * y la pantalla no pierde el sitio ni lo seleccionado con el mando.
     */
    private fun stableId(key: String, seen: HashSet<Long>): Long {
        var h = -3750763034362895579L
        for (c in key) h = (h xor c.code.toLong()) * 1099511628211L
        var id = (h ushr 2).coerceAtLeast(1)
        while (!seen.add(id)) id++
        return id
    }

    /** Lista con datos Xtream (también una M3U cuyo enlace lleva usuario y contraseña), o null. */
    fun xtreamOf(p: Playlist): Playlist? = if (p.type == "XTREAM") p
        else detectXtream(p.url)?.let { (s, u, pw) -> p.copy(server = s, username = u, password = pw) }

    /** Consulta la caducidad y la guarda en la lista. */
    suspend fun updateExpiry(p: Playlist) {
        val x = xtreamOf(p) ?: return
        runCatching { accountInfo(x) }.onSuccess { db.playlists().setExpiry(p.id, it.expDate) }
    }

    suspend fun accountInfo(p0: Playlist): AccountInfo = withContext(Dispatchers.IO) {
        val p = xtreamOf(p0) ?: error("La lista no tiene datos de cuenta")
        val j = JSONObject(getText("${base(p)}/player_api.php?username=${enc(p.username)}&password=${enc(p.password)}"))
        val u = j.getJSONObject("user_info")
        AccountInfo(
            status = u.optString("status", "?"),
            expDate = u.optString("exp_date").toLongOrNull() ?: 0,
            maxConnections = u.optString("max_connections", "?"),
            activeConnections = u.optString("active_cons", "?"),
            created = u.optString("created_at").toLongOrNull() ?: 0,
            isTrial = u.optString("is_trial") == "1"
        )
    }

    private fun enc(s: String) = Uri.encode(s)

    /** Descarga la lista y la guarda en la base de datos. Sin [force], si se acaba de actualizar no la vuelve a bajar. */
    suspend fun refresh(p: Playlist, force: Boolean = false): Unit = withContext(Dispatchers.IO) {
        val key = freshKey(p, "live")
        lock(key).withLock {
            if (!force && isFresh(key) && db.channels().count(p.id) > 0) return@withLock
            val done: suspend () -> Unit = {
                db.playlists().setUpdated(p.id, System.currentTimeMillis())
                markFresh(key)
            }
            if (p.type == "XTREAM") refreshXtream(p, done) else refreshM3u(p, done)
        }
    }

    /** Una sola actualización a la vez por sección: si se vuelve a entrar mientras guarda, se espera a esa y no se baja otra. */
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private fun lock(key: String) = locks.getOrPut(key) { Mutex() }

    /** Guardar lo ya descargado termina siempre, aunque se salga de la pantalla (si no, habría que empezar de cero). */
    private suspend fun save(done: suspend () -> Unit, block: suspend () -> Unit) = withContext(NonCancellable) { db.withTransaction { block() }; done() }

    private suspend fun refreshXtream(p: Playlist, done: suspend () -> Unit) {
        val b = base(p)
        val auth = "username=${enc(p.username)}&password=${enc(p.password)}"
        val (names, order) = retrying(3, wait = { 1500L * it }) { categories("$b/player_api.php?$auth&action=get_live_categories") }
        val rows = retrying(3, wait = { 1500L * it }) {
            fetch("$b/player_api.php?$auth&action=get_live_streams") { readRows(it) }.also { if (it.isEmpty()) error("el servidor devolvió la lista vacía") }
        }.sortedWith(compareBy({ order[it.cat] ?: Int.MAX_VALUE }, { it.num }))
        val seen = HashSet<Long>()
        save(done) {
            val sync = channelSync(p.id)
            for (o in rows) {
                val url = "$b/live/${p.username}/${p.password}/${o.id}.${p.streamFormat}"
                sync.add(Channel(id = stableId("${p.id}|$url", seen), playlistId = p.id, groupName = names[o.cat] ?: "Sin categoría", name = o.name,
                    logo = o.img.ifBlank { null }, url = url, idx = 0))
            }
            sync.finish()
        }
    }

    private suspend fun refreshM3u(p: Playlist, done: suspend () -> Unit) {
        cacheDir.listFiles { f -> f.name.startsWith("lista_") && System.currentTimeMillis() - f.lastModified() > 3_600_000 }?.forEach { it.delete() }
        // Primero se baja entera a un archivo temporal; la base de datos solo se toca cuando ya está completa
        val tmp = File.createTempFile("lista_", ".tmp", cacheDir)
        try {
            val charset = retrying(3, wait = { 1500L * it }) {
                fetch(p.url.trim()) { r ->
                    val body = r.body!!
                    tmp.outputStream().use { out -> body.byteStream().copyTo(out, 64 * 1024) }
                    body.contentType()?.charset() ?: Charsets.UTF_8
                }
            }
            save(done) { importM3u(p, tmp, charset) }
        } finally { tmp.delete() }
    }

    private suspend fun importM3u(p: Playlist, file: File, charset: java.nio.charset.Charset) {
        // Lista con cuenta cuyo catálogo ya se ha bajado por la API (más completo): no se pisa con el de la M3U
        val keepVod = xtreamOf(p) != null && prefs.downloadedAt(freshKey(p, "movie")) > 0
        // Fecha de alta: lo ya visto conserva su fecha; lo nuevo, ahora (salvo la primera importación)
        val known = if (keepVod) emptyMap() else db.vod().addedMap(p.id).associate { it.url to it.added }
        val now = System.currentTimeMillis() / 1000
        fun addedFor(u: String) = known[u] ?: if (known.isEmpty()) 0L else now
        val chs = channelSync(p.id); val vods = if (keepVod) null else vodSync(p.id, "movie", "episode")
        val chSeen = HashSet<Long>(); val vodSeen = HashSet<Long>()
        var idx = 0; var vidx = 0
        file.inputStream().reader(charset).buffered().use { reader ->
            var name: String? = null; var logo: String? = null; var group: String? = null; var extGrp: String? = null
            while (true) {
                val line = reader.readLine()?.trim() ?: break
                when {
                    line.isEmpty() -> {}
                    line.startsWith("#EXTINF", true) -> { logo = attr(line, "tvg-logo"); group = attr(line, "group-title"); name = nameOf(line) }
                    line.startsWith("#EXTGRP:", true) -> extGrp = line.substring(8).trim()
                    line.startsWith("#") -> {}
                    !line.contains("://") -> {}   // no es un enlace (p. ej. una página de error)
                    else -> {
                        val grp = (group ?: extGrp)?.ifBlank { null } ?: "Sin categoría"
                        val nm = name?.ifBlank { null } ?: line.substringAfterLast('/')
                        val img = logo?.ifBlank { null }
                        val kind = vodKind(line)
                        if (kind == null) {
                            chs.add(Channel(id = stableId("${p.id}|$line", chSeen), playlistId = p.id, groupName = grp, name = nm, logo = img, url = line, idx = 0))
                            idx++
                        } else {
                            if (vods != null) {
                                val ep = if (kind == "episode") parseEpisode(nm) else null
                                vods.add(Vod(id = stableId("${p.id}|$kind|$line", vodSeen), playlistId = p.id, kind = kind, category = grp, name = nm, poster = img,
                                    url = line, series = ep?.first ?: "", season = ep?.second ?: 0, episode = ep?.third ?: 0, idx = 0, added = addedFor(line)))
                            }
                            vidx++
                        }
                        name = null; logo = null; group = null
                    }
                }
            }
        }
        // Respuesta vacía o página de error: al fallar aquí se deshace todo y se conserva la lista anterior
        if (idx == 0 && vidx == 0) error("el servidor no devolvió ningún canal")
        chs.finish(); vods?.finish()
    }

    /** Categorías de la API: (id -> nombre, id -> orden). */
    private suspend fun categories(url: String): Pair<Map<String, String>, Map<String, Int>> {
        val cats = JSONArray(getText(url))
        val names = HashMap<String, String>(); val order = HashMap<String, Int>()
        for (i in 0 until cats.length()) { val c = cats.getJSONObject(i); val id = c.optString("category_id"); names[id] = c.optString("category_name"); order[id] = i }
        return names to order
    }

    /** En listas M3U los enlaces de pelis y series llevan /movie/ o /series/ (formato Xtream). */
    private fun vodKind(url: String): String? = when {
        url.contains("/movie/", true) -> "movie"
        url.contains("/series/", true) -> "episode"
        else -> null
    }

    /** "Serie S01E02 ..." -> (Serie, 1, 2) */
    private val epRx = Regex("""(.*?)[\s._-]*[Ss](\d{1,2})\s*[Ee](\d{1,3})""")
    private fun parseEpisode(name: String): Triple<String, Int, Int> {
        val m = epRx.find(name)
        return if (m != null) Triple(m.groupValues[1].trim().ifBlank { name }, m.groupValues[2].toInt(), m.groupValues[3].toInt())
        else Triple(name, 0, 0)
    }

    /** Pelis o series (Xtream). Se descarga al entrar en la sección. Devuelve false si la lista no es Xtream. */
    suspend fun refreshVod(p0: Playlist, kind: String, force: Boolean = false, onAttempt: (Int) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        val p = xtreamOf(p0) ?: return@withContext false
        val key = freshKey(p0, kind)
        lock(key).withLock {
            if (!force && isFresh(key) && db.vod().count(p0.id, kind) > 0) return@withLock
            // Hasta 10 intentos: los servidores a veces fallan o devuelven la lista vacía
            retrying(10, onAttempt, { minOf(1500L * it, 8000L) }) { loadVod(p0, p, kind) { markFresh(key) } }
        }
        true
    }

    private class Row(val cat: String, val num: Int, val name: String, val img: String, val id: String, val ext: String, val year: String, val added: Long)

    /** Lee canales, pelis o series en streaming: listas enormes sin agotar la memoria de la tele. */
    private fun readRows(r: Response): List<Row> {
        val rows = ArrayList<Row>()
        val jr = android.util.JsonReader(r.body!!.charStream())
        fun str(): String = when (jr.peek()) {
            android.util.JsonToken.STRING, android.util.JsonToken.NUMBER -> jr.nextString()
            android.util.JsonToken.BOOLEAN -> jr.nextBoolean().toString()
            android.util.JsonToken.NULL -> { jr.nextNull(); "" }
            else -> { jr.skipValue(); "" }
        }
        if (jr.peek() != android.util.JsonToken.BEGIN_ARRAY) error("Respuesta no válida del servidor")
        jr.beginArray()
        while (jr.hasNext()) {
            var cat = ""; var num = 0; var name = ""; var img = ""; var id = ""; var ext = "mp4"; var year = ""; var added = 0L
            jr.beginObject()
            while (jr.hasNext()) {
                when (jr.nextName()) {
                    "category_id" -> cat = str()
                    "num" -> num = str().toIntOrNull() ?: 0
                    "name" -> name = str()
                    "stream_icon", "cover" -> str().let { if (it.isNotBlank()) img = it }
                    "stream_id", "series_id" -> id = str()
                    "container_extension" -> str().let { if (it.isNotBlank()) ext = it }
                    "year" -> str().let { if (it.isNotBlank() && it != "null") year = it }
                    "added", "last_modified" -> str().toLongOrNull()?.let { if (it > added) added = it }
                    "releaseDate", "release_date" -> str().let { if (year.isBlank() && it.length >= 4) year = it.take(4) }
                    else -> jr.skipValue()
                }
            }
            jr.endObject()
            rows += Row(cat, num, name, img, id, ext, year, added)
        }
        return rows
    }

    private suspend fun loadVod(p0: Playlist, p: Playlist, kind: String, done: suspend () -> Unit) {
        val b = base(p)
        val auth = "username=${enc(p.username)}&password=${enc(p.password)}"
        val (catAction, listAction) = if (kind == "movie") "get_vod_categories" to "get_vod_streams" else "get_series_categories" to "get_series"
        val (catNames, order) = categories("$b/player_api.php?$auth&action=$catAction")
        val rows = fetch("$b/player_api.php?$auth&action=$listAction") { readRows(it) }
            .sortedWith(compareBy({ order[it.cat] ?: Int.MAX_VALUE }, { it.num }))
        if (rows.isEmpty()) error("El servidor devolvió la lista vacía")
        val seen = HashSet<Long>()
        val out = rows.map { o ->
            val cat = catNames[o.cat] ?: "Sin categoría"
            val url = if (kind == "movie") "$b/movie/${p.username}/${p.password}/${o.id}.${o.ext}" else o.id
            Vod(id = stableId("${p0.id}|$kind|$url", seen), playlistId = p0.id, kind = kind, category = cat, name = o.name, poster = o.img.ifBlank { null },
                url = url, year = o.year, idx = 0, added = o.added)
        }
        // Todo de una vez: la pantalla nunca ve la lista a medias
        save(done) {
            val sync = vodSync(p0.id, kind)
            out.forEach { sync.add(it) }
            sync.finish()
        }
    }

    data class VodInfo(val plot: String, val genre: String, val duration: String, val cast: String)

    /** Ficha de una peli (Xtream). */
    suspend fun movieInfo(p0: Playlist, v: Vod): VodInfo? = withContext(Dispatchers.IO) {
        val p = xtreamOf(p0) ?: return@withContext null
        val id = v.url.substringAfterLast('/').substringBefore('.')
        runCatching {
            val j = JSONObject(getText("${base(p)}/player_api.php?username=${enc(p.username)}&password=${enc(p.password)}&action=get_vod_info&vod_id=$id"))
            val i = j.optJSONObject("info") ?: JSONObject()
            VodInfo(i.optString("plot").ifBlank { i.optString("description") }, i.optString("genre"), i.optString("duration"), i.optString("cast"))
        }.getOrNull()
    }

    data class Episode(val season: Int, val num: Int, val title: String, val url: String, val image: String?)
    data class SeriesData(val info: VodInfo?, val episodes: List<Episode>)

    /** Cliente con tiempo máximo por petición: si el servidor se queda colgado, se corta y se reintenta. */
    private val quick = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    /** Temporadas y episodios de una serie: Xtream por API, M3U desde la base de datos. */
    suspend fun seriesInfo(p0: Playlist, v: Vod, onAttempt: (Int) -> Unit = {}): SeriesData = withContext(Dispatchers.IO) {
        val p = xtreamOf(p0)
        if (p == null || v.series.isNotEmpty()) {
            val eps = db.vod().episodes(p0.id, v.series.ifBlank { v.name })
            return@withContext SeriesData(null, eps.map { Episode(it.season, it.episode, it.name, it.url, it.poster) })
        }
        val b = base(p)
        val url = "$b/player_api.php?username=${enc(p.username)}&password=${enc(p.password)}&action=get_series_info&series_id=${v.url}"
        // Hasta 6 intentos de 20 s como máximo cada uno
        val j = retrying(6, onAttempt, { 1000L * it }) {
            JSONObject(getText(url, quick)).also { if (it.opt("episodes") == null) error("respuesta sin episodios") }
        }
        val i = j.optJSONObject("info") ?: JSONObject()
        val info = VodInfo(i.optString("plot"), i.optString("genre"), "", i.optString("cast"))
        val eps = ArrayList<Episode>()
        // Según el servidor, "episodes" es {"1":[...],"2":[...]} o [[...],[...]]
        val groups = ArrayList<Pair<String, JSONArray>>()
        j.optJSONObject("episodes")?.let { e -> e.keys().forEach { k -> e.optJSONArray(k)?.let { groups += k to it } } }
        j.optJSONArray("episodes")?.let { e -> for (g in 0 until e.length()) {
            val x = e.opt(g)
            if (x is JSONArray) groups += "${g + 1}" to x else if (x is JSONObject) groups += "${x.optInt("season", 1)}" to JSONArray().put(x)
        } }
        groups.forEach { (k, arr) ->
            for (x in 0 until arr.length()) {
                val o = arr.optJSONObject(x) ?: continue
                eps += Episode(o.optInt("season", k.toIntOrNull() ?: 0), o.optInt("episode_num"), o.optString("title"),
                    "$b/series/${p.username}/${p.password}/${o.optString("id")}.${o.optString("container_extension", "mp4")}",
                    o.optJSONObject("info")?.optString("movie_image")?.ifBlank { null })
            }
        }
        SeriesData(info, eps.sortedWith(compareBy({ it.season }, { it.num })))
    }

    private val liveRx = Regex("""^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(?:\.\w+)?$""", RegexOption.IGNORE_CASE)
    private class EpgEntry(val list: List<Program>, val at: Long)
    private val epgMap = java.util.concurrent.ConcurrentHashMap<String, EpgEntry>()
    fun epgCached(url: String): List<Program> = epgMap[url]?.list ?: emptyList()

    /** Programas de ahora y siguientes de un canal (Xtream). Vacío si el proveedor no da guía; nunca falla. */
    suspend fun epg(url: String): List<Program> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis() / 1000
        // Se repite cuando se acaba lo que hay; si vino vacío, no se insiste en un buen rato
        epgMap[url]?.let { e -> if (now - e.at < 60 || (if (e.list.isEmpty()) now - e.at < 1800 else e.list.last().start > now)) return@withContext e.list }
        val (host, user, pass, id) = liveRx.find(url)?.destructured ?: return@withContext emptyList()
        val list = try {
            val a = JSONObject(getText("$host/player_api.php?username=${enc(Uri.decode(user))}&password=${enc(Uri.decode(pass))}&action=get_short_epg&stream_id=$id&limit=6", quick))
                .optJSONArray("epg_listings") ?: JSONArray()
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val s = o.optString("start_timestamp").toLongOrNull() ?: return@mapNotNull null
                val e = o.optString("stop_timestamp").toLongOrNull() ?: return@mapNotNull null
                val raw = o.optString("title")
                val t = runCatching { String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT), Charsets.UTF_8) }.getOrDefault(raw).trim()
                Program(s, e, t).takeIf { t.isNotBlank() && e > s && e > now }
            }.sortedBy { it.start }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { emptyList() }
        epgMap[url] = EpgEntry(list, now)
        list
    }

    private fun attr(line: String, key: String): String? {
        val k = "$key=\""
        val i = line.indexOf(k, ignoreCase = true)
        if (i < 0) return null
        val s = i + k.length
        val e = line.indexOf('"', s)
        return if (e < 0) null else line.substring(s, e)
    }

    /** El nombre va tras la última coma que esté fuera de comillas. */
    private fun nameOf(line: String): String {
        var inQ = false
        var last = -1
        line.forEachIndexed { i, c -> if (c == '"') inQ = !inQ else if (c == ',' && !inQ) last = i }
        return if (last >= 0) line.substring(last + 1).trim() else line
    }
}
