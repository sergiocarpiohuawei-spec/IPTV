package com.carpio.tv.data

import androidx.room.withTransaction
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

const val USER_AGENT = "CarpioTV/0.1"

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

data class AccountInfo(
    val status: String, val expDate: Long, val maxConnections: String,
    val activeConnections: String, val created: Long, val isTrial: Boolean
)

class Repo(private val db: AppDb) {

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

    private fun getText(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            return r.body!!.string()
        }
    }

    /** Lista con datos Xtream (también una M3U cuyo enlace lleva usuario y contraseña), o null. */
    fun xtreamOf(p: Playlist): Playlist? = if (p.type == "XTREAM") p
        else detectXtream(p.url)?.let { (s, u, pw) -> p.copy(server = s, username = u, password = pw) }

    /** Consulta la caducidad y la guarda en la lista. */
    suspend fun updateExpiry(p: Playlist) {
        val x = xtreamOf(p) ?: return
        runCatching { accountInfo(x) }.onSuccess { db.playlists().update(p.copy(expDate = it.expDate)) }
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

    /** Descarga la lista y la guarda en la base de datos. */
    suspend fun refresh(p: Playlist) = withContext(Dispatchers.IO) {
        val chDao = db.channels()
        val vodDao = db.vod()
        val vbuf = ArrayList<Vod>(2000)
        var vfirst = true
        var vidx = 0
        // Fecha de alta: lo ya visto conserva su fecha; lo nuevo, ahora (salvo la primera importación)
        val known = if (p.type != "XTREAM") vodDao.addedMap(p.id).associate { it.url to it.added } else emptyMap()
        val now = System.currentTimeMillis() / 1000
        fun addedFor(u: String) = known[u] ?: if (known.isEmpty()) 0L else now
        suspend fun vflush() {
            if (vfirst && p.type != "XTREAM") { vodDao.clear(p.id, listOf("movie", "episode")); vfirst = false }
            if (vbuf.isNotEmpty()) { vodDao.insertAll(vbuf.toList()); vbuf.clear() }
        }
        val buffer = ArrayList<Channel>(2000)
        var idx = 0
        var first = true
        suspend fun flush() {
            if (first) { chDao.clear(p.id); first = false }
            if (buffer.isNotEmpty()) { chDao.insertAll(buffer.toList()); buffer.clear() }
        }
        var exp = p.expDate
        runCatching { exp = accountInfo(p).expDate }
        if (p.type == "XTREAM") {
            
            val b = base(p)
            val auth = "username=${enc(p.username)}&password=${enc(p.password)}"
            val cats = JSONArray(getText("$b/player_api.php?$auth&action=get_live_categories"))
            val catNames = HashMap<String, String>()
            val order = HashMap<String, Int>()
            for (i in 0 until cats.length()) {
                val c = cats.getJSONObject(i)
                catNames[c.optString("category_id")] = c.optString("category_name")
                order[c.optString("category_id")] = i
            }
            val streams = JSONArray(getText("$b/player_api.php?$auth&action=get_live_streams"))
            val list = (0 until streams.length()).map { streams.getJSONObject(it) }
                .sortedWith(compareBy({ order[it.optString("category_id")] ?: Int.MAX_VALUE }, { it.optInt("num") }))
            for (s in list) {
                val id = s.optString("stream_id")
                buffer += Channel(
                    playlistId = p.id,
                    groupName = catNames[s.optString("category_id")] ?: "Sin categoría",
                    name = s.optString("name"),
                    logo = s.optString("stream_icon").ifBlank { null },
                    url = "$b/live/${p.username}/${p.password}/$id.${p.streamFormat}",
                    idx = idx++
                )
                if (buffer.size >= 2000) flush()
            }
        } else {
            val req = Request.Builder().url(p.url.trim()).header("User-Agent", USER_AGENT).build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                val reader = r.body!!.charStream().buffered()
                var pendingName: String? = null
                var pendingLogo: String? = null
                var pendingGroup: String? = null
                var extGrp: String? = null
                while (true) {
                    val line = reader.readLine()?.trim() ?: break
                    if (line.isEmpty()) continue
                    when {
                        line.startsWith("#EXTINF", true) -> {
                            pendingLogo = attr(line, "tvg-logo")
                            pendingGroup = attr(line, "group-title")
                            pendingName = nameOf(line)
                        }
                        line.startsWith("#EXTGRP:", true) -> extGrp = line.substring(8).trim()
                        line.startsWith("#") -> {}
                        else -> {
                            val grp = (pendingGroup ?: extGrp)?.ifBlank { null } ?: "Sin categoría"
                            val nm = pendingName ?: line.substringAfterLast('/')
                            val kind = vodKind(line)
                            if (kind != null) {
                                val ep = if (kind == "episode") parseEpisode(nm) else null
                                vbuf += Vod(playlistId = p.id, kind = kind, category = grp, name = nm, poster = pendingLogo?.ifBlank { null },
                                    url = line, series = ep?.first ?: "", season = ep?.second ?: 0, episode = ep?.third ?: 0, idx = vidx++, added = addedFor(line))
                                pendingName = null; pendingLogo = null; pendingGroup = null
                                if (vbuf.size >= 2000) vflush()
                                continue
                            }
                            buffer += Channel(
                                playlistId = p.id,
                                groupName = (pendingGroup ?: extGrp)?.ifBlank { null } ?: "Sin categoría",
                                name = pendingName ?: line.substringAfterLast('/'),
                                logo = pendingLogo?.ifBlank { null },
                                url = line,
                                idx = idx++
                            )
                            pendingName = null; pendingLogo = null; pendingGroup = null
                            if (buffer.size >= 2000) flush()
                        }
                    }
                }
            }
        }
        flush()
        if (p.type != "XTREAM") vflush()
        db.playlists().update(p.copy(lastUpdated = System.currentTimeMillis(), expDate = exp))
        idx
    }

    /** En listas M3U los enlaces de pelis y series llevan /movie/ o /series/ (formato Xtream). */
    private fun vodKind(url: String): String? = when {
        url.contains("/movie/", true) -> "movie"
        url.contains("/series/", true) -> "episode"
        else -> null
    }

    /** "Serie S01E02 ..." -> (Serie, 1, 2) */
    private fun parseEpisode(name: String): Triple<String, Int, Int> {
        val m = Regex("""(.*?)[\s._-]*[Ss](\d{1,2})\s*[Ee](\d{1,3})""").find(name)
        return if (m != null) Triple(m.groupValues[1].trim().ifBlank { name }, m.groupValues[2].toInt(), m.groupValues[3].toInt())
        else Triple(name, 0, 0)
    }

    /** Pelis o series (Xtream). Solo se descarga al entrar en la sección. Devuelve false si la lista no es Xtream. */
    suspend fun refreshVod(p0: Playlist, kind: String, onAttempt: (Int) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        val p = xtreamOf(p0) ?: return@withContext false
        // Hasta 10 intentos: los servidores a veces fallan o devuelven la lista vacía
        var last: Throwable? = null
        for (n in 1..10) {
            onAttempt(n)
            try { loadVod(p0, p, kind); return@withContext true }
            catch (e: Throwable) { last = e; kotlinx.coroutines.delay(minOf(1500L * n, 8000L)) }
        }
        throw last!!
    }

    private suspend fun loadVod(p0: Playlist, p: Playlist, kind: String) {
        val b = base(p)
        val auth = "username=${enc(p.username)}&password=${enc(p.password)}"
        val (catAction, listAction) = if (kind == "movie") "get_vod_categories" to "get_vod_streams" else "get_series_categories" to "get_series"
        val cats = JSONArray(getText("$b/player_api.php?$auth&action=$catAction"))
        val catNames = HashMap<String, String>(); val order = HashMap<String, Int>()
        for (i in 0 until cats.length()) { val c = cats.getJSONObject(i); catNames[c.optString("category_id")] = c.optString("category_name"); order[c.optString("category_id")] = i }
        // Lectura en streaming: listas enormes sin agotar la memoria de la tele
        class Row(val cat: String, val num: Int, val name: String, val img: String, val id: String, val ext: String, val year: String, val added: Long)
        val rows = ArrayList<Row>()
        val req = Request.Builder().url("$b/player_api.php?$auth&action=$listAction").header("User-Agent", USER_AGENT).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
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
        }
        if (rows.isEmpty()) error("El servidor devolvió la lista vacía")
        rows.sortWith(compareBy({ order[it.cat] ?: Int.MAX_VALUE }, { it.num }))
        val out = rows.mapIndexed { i, o ->
            val cat = catNames[o.cat] ?: "Sin categoría"
            if (kind == "movie") Vod(playlistId = p0.id, kind = "movie", category = cat, name = o.name, poster = o.img.ifBlank { null },
                url = "$b/movie/${p.username}/${p.password}/${o.id}.${o.ext}", year = o.year, idx = i, added = o.added)
            else Vod(playlistId = p0.id, kind = "series", category = cat, name = o.name, poster = o.img.ifBlank { null }, url = o.id, year = o.year, idx = i, added = o.added)
        }
        // Borrar e insertar de una vez: la pantalla nunca ve la lista vacía a medias
        db.withTransaction {
            db.vod().clear(p0.id, listOf(kind))
            out.chunked(2000).forEach { db.vod().insertAll(it) }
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

    /** Temporadas y episodios de una serie: Xtream por API, M3U desde la base de datos. */
    /** Cliente con tiempo máximo por petición: si el servidor se queda colgado, se corta y se reintenta. */
    private val quick = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    suspend fun seriesInfo(p0: Playlist, v: Vod, onAttempt: (Int) -> Unit = {}): SeriesData = withContext(Dispatchers.IO) {
        val p = xtreamOf(p0)
        if (p == null || v.series.isNotEmpty()) {
            val eps = db.vod().episodes(p0.id, v.series.ifBlank { v.name })
            return@withContext SeriesData(null, eps.map { Episode(it.season, it.episode, it.name, it.url, it.poster) })
        }
        val b = base(p)
        val url = "$b/player_api.php?username=${enc(p.username)}&password=${enc(p.password)}&action=get_series_info&series_id=${v.url}"
        // Hasta 6 intentos de 20 s como máximo cada uno
        var got: JSONObject? = null; var last: Throwable? = null
        for (n in 1..6) {
            onAttempt(n)
            try {
                val txt = quick.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}"); r.body!!.string()
                }
                val o = JSONObject(txt)
                if (o.opt("episodes") == null) error("respuesta sin episodios")
                got = o; break
            } catch (e: Throwable) { last = e; kotlinx.coroutines.delay(1000L * n) }
        }
        val j = got ?: throw (last ?: IllegalStateException("sin respuesta"))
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

    /** Hasta 3 intentos (los servidores IPTV fallan a menudo con peticiones grandes). */
    private fun <T> retry(block: () -> T): T {
        var last: Throwable? = null
        repeat(3) { n ->
            try { return block() } catch (e: Throwable) { last = e; Thread.sleep(800L * (n + 1)) }
        }
        throw last!!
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
