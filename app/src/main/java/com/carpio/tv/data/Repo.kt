package com.carpio.tv.data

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
        db.playlists().update(p.copy(lastUpdated = System.currentTimeMillis(), expDate = exp))
        idx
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
