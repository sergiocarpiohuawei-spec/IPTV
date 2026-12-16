package com.carpio.tv.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/** Descargas al móvil para ver sin conexión (DownloadManager del sistema, con notificación). */
object Downloads {
    data class State(val status: Int, val done: Long, val total: Long) {
        val ok get() = status == DownloadManager.STATUS_SUCCESSFUL
        val failed get() = status == DownloadManager.STATUS_FAILED || status == -1
    }

    fun dir(c: Context): File = (c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(c.filesDir, "movies")).also { it.mkdirs() }
    fun free(c: Context): Long = runCatching { StatFs(dir(c).path).availableBytes }.getOrDefault(-1)

    /** Tamaño del archivo en el servidor (HEAD; si no lo da, pide 1 byte y mira Content-Range). null = desconocido. */
    suspend fun remoteSize(url: String): Long? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url).head().header("User-Agent", USER_AGENT).build()).execute().use { r ->
                r.header("Content-Length")?.toLongOrNull()?.takeIf { r.isSuccessful && it > 0 }
            }
        }.getOrNull() ?: runCatching {
            http.newCall(Request.Builder().url(url).header("Range", "bytes=0-0").header("User-Agent", USER_AGENT).build()).execute().use { r ->
                r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
            }
        }.getOrNull()
    }

    fun start(c: Context, url: String, title: String): Pair<Long, String> {
        val ext = url.substringAfterLast('.', "mp4").substringBefore('?').takeIf { it.length in 2..4 } ?: "mp4"
        val f = File(dir(c), "${title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(80)}_${url.hashCode().toUInt()}.$ext")
        f.delete()
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setDescription("CarpioTV · descarga para ver sin conexión")
            .addRequestHeader("User-Agent", USER_AGENT)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(f))
        val id = (c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
        return id to f.absolutePath
    }

    fun states(c: Context, ids: List<Long>): Map<Long, State> {
        if (ids.isEmpty()) return emptyMap()
        val dm = c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val out = HashMap<Long, State>()
        runCatching {
            dm.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { q ->
                while (q.moveToNext()) {
                    val id = q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
                    out[id] = State(q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
                }
            }
        }
        return out
    }

    /** Cancela (si sigue bajando) y borra el archivo. */
    suspend fun delete(c: Context, db: AppDb, d: Download) = withContext(Dispatchers.IO) {
        runCatching { (c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(d.dmId) }
        File(d.path).delete()
        db.downloads().remove(d.url)
    }

    /** Enlace local si la descarga terminó; si no, null. */
    fun localFile(c: Context, d: Download?): String? {
        d ?: return null
        val f = File(d.path)
        if (!f.exists()) return null
        return if (states(c, listOf(d.dmId))[d.dmId]?.ok == true || (d.size > 0 && f.length() >= d.size)) Uri.fromFile(f).toString() else null
    }

    fun human(b: Long): String = when {
        b < 0 -> "?"
        b >= 1L shl 30 -> String.format("%.2f GB", b / 1073741824.0)
        else -> String.format("%.0f MB", b / 1048576.0)
    }
}
