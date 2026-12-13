package com.carpio.tv.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

private const val BASE = "https://raw.githubusercontent.com/sergiocarpiohuawei-spec/iptv/main"

data class UpdateInfo(val versionCode: Int, val versionName: String, val notes: String)

/** Lee version.json del repositorio. */
suspend fun checkUpdate(): UpdateInfo = withContext(Dispatchers.IO) {
    val txt = http.newCall(Request.Builder().url("$BASE/version.json?t=${System.currentTimeMillis()}").build())
        .execute().use { if (!it.isSuccessful) error("HTTP ${it.code}"); it.body!!.string() }
    val j = JSONObject(txt)
    UpdateInfo(j.getInt("versionCode"), j.getString("versionName"), j.optString("notes"))
}

/** Descarga el APK (informando del progreso 0..1) y abre el instalador de Android. */
suspend fun downloadAndInstall(ctx: Context, progress: (Float) -> Unit) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val f = File(dir, "CarpioTV.apk")
        http.newCall(Request.Builder().url("$BASE/apk/CarpioTV.apk").build()).execute().use { r ->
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
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    })
}
