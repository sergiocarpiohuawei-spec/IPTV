package com.carpio.tv.data

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

private const val REPO = "sergiocarpiohuawei-spec/iptv"
private fun base(ref: String) = "https://raw.githubusercontent.com/$REPO/$ref"

/**
 * Última publicación del repositorio. Los archivos de "main" se sirven de una copia de hasta 5 minutos (y añadir
 * "?t=..." no la evita); pidiéndolos por su publicación exacta son siempre los nuevos, y el aviso y el APK coinciden.
 * Si no se puede consultar, se usa "main" como antes.
 */
private fun latestRef(): String = runCatching {
    http.newCall(Request.Builder().url("https://api.github.com/repos/$REPO/commits/main")
        .header("Accept", "application/vnd.github.sha").build())
        .execute().use { if (it.isSuccessful) it.body!!.string().trim() else "" }
}.getOrDefault("").takeIf { Regex("[0-9a-f]{40}").matches(it) } ?: "main"

data class UpdateInfo(val versionCode: Int, val versionName: String, val notes: String, val ref: String = "main")

/** Lee version.json del repositorio. */
suspend fun checkUpdate(): UpdateInfo = withContext(Dispatchers.IO) {
    val ref = latestRef()
    val txt = http.newCall(Request.Builder().url("${base(ref)}/version.json").build())
        .execute().use { if (!it.isSuccessful) error("HTTP ${it.code}"); it.body!!.string() }
    val j = JSONObject(txt)
    // Novedades acumuladas: todas las versiones posteriores a la instalada, la más nueva primero
    val cur = com.carpio.tv.BuildConfig.VERSION_CODE
    val h = j.optJSONArray("history")
    val acc = if (h == null) "" else (0 until h.length()).map { h.getJSONObject(it) }
        .filter { it.optInt("code") > cur }.sortedByDescending { it.optInt("code") }
        .joinToString("\n") { "• v${it.optString("name")}: ${it.optString("notes")}" }
    UpdateInfo(j.getInt("versionCode"), j.getString("versionName"), acc.ifBlank { j.optString("notes") }, ref)
}

/** Descarga el APK (informando del progreso 0..1) y abre el instalador de Android. */
suspend fun downloadAndInstall(ctx: Context, ref: String, progress: (Float) -> Unit) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val f = File(dir, "CarpioTV.apk")
        http.newCall(Request.Builder().url("${base(ref)}/apk/CarpioTV.apk").build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val body = r.body!!
            val total = body.contentLength().toFloat()
            var done = 0L
            body.byteStream().use { inp ->
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) withContext(Dispatchers.Main) { progress(done / total) }
                    }
                }
            }
        }
        f
    }
    installApk(ctx, file)
}

/** Instala con PackageInstaller (más fiable en Fire TV que abrir el APK). */
fun installApk(ctx: Context, file: File) {
    val pi = ctx.packageManager.packageInstaller
    val params = android.content.pm.PackageInstaller.SessionParams(
        android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL
    )
    val id = pi.createSession(params)
    pi.openSession(id).use { session ->
        session.openWrite("CarpioTV.apk", 0, file.length()).use { out ->
            file.inputStream().use { it.copyTo(out) }
            session.fsync(out)
        }
        val intent = Intent(ctx, InstallReceiver::class.java)
        val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
            (if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
        val pending = android.app.PendingIntent.getBroadcast(ctx, id, intent, flags)
        session.commit(pending.intentSender)
    }
}

/** Recibe el estado de la instalación: si Android pide confirmación, abre su ventana. */
class InstallReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999)
        if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (status != android.content.pm.PackageInstaller.STATUS_SUCCESS) {
            val msg = intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error $status"
            android.widget.Toast.makeText(ctx, "No se pudo instalar: $msg", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
