package com.carpio.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carpio.tv.App
import com.carpio.tv.BuildConfig
import com.carpio.tv.MainActivity
import com.carpio.tv.data.Channel
import com.carpio.tv.data.RECEIVER_PORT
import com.carpio.tv.data.localIp

/** Pantalla del Fire TV: espera a que el móvil le envíe un canal y lo reproduce a pantalla completa. */
@Composable
fun ReceiverScreen(act: MainActivity, app: App, openLists: () -> Unit) {
    val ctl = remember { PlayerController(act, app.prefs.bufferSeconds, app.prefs.aspectMode) }
    DisposableEffect(Unit) { onDispose { ctl.release() } }
    val cmd = incoming.value
    // Peli o episodio enviado desde el móvil: se abre en el reproductor de pelis (con avance, pistas, etc.)
    var vod by remember { mutableStateOf<Triple<List<PlayItem>, Int, Long>?>(null) }
    LaunchedEffect(cmd) {
        if (cmd == null) return@LaunchedEffect
        if (cmd == "stop") { ctl.stop(); vod = null }
        else runCatching {
            val j = org.json.JSONObject(cmd)
            if (j.optBoolean("vod")) {
                ctl.stop(); vod = null
                kotlinx.coroutines.delay(50)
                val sk = j.optString("seriesKey")
                val arr = j.optJSONArray("items")
                vod = if (arr != null && arr.length() > 0) Triple((0 until arr.length()).map { k -> arr.getJSONObject(k).let { o ->
                        PlayItem(o.optString("name"), o.getString("url"), o.optString("poster").ifBlank { null }, sk, cover = o.optString("cover").ifBlank { null }) } },
                    j.optInt("start").coerceIn(0, arr.length() - 1), j.optLong("pos"))
                else Triple(listOf(PlayItem(j.optString("name"), j.getString("url"), j.optString("poster").ifBlank { null }, sk)), 0, j.optLong("pos"))
            } else {
                vod = null
                ctl.play(Channel(0, 0, "", j.optString("name"), null, j.getString("url"), 0), emptyList())
            }
        }
        incoming.value = null
    }
    // Al salir a la pantalla de inicio se corta y al volver sigue (con una peli lo gestiona su reproductor)
    DisposableEffect(vod == null) {
        val stop = { ctl.suspendPlayback() }; val resume = { ctl.resumePlayback() }
        if (vod == null) { act.stopPlayback = stop; act.resumePlayback = resume }
        onDispose {
            if (act.stopPlayback === stop) act.stopPlayback = null
            if (act.resumePlayback === resume) act.resumePlayback = null
        }
    }
    vod?.let { (l, st, pos) -> key(l[st].url) { VodPlayer(act, app, l, st, pos) { vod = null } }; return }
    BackHandler(ctl.current != null) { ctl.stop() }
    if (ctl.current != null) { TvPlayer(ctl) { app.prefs.bufferSeconds = it; ctl.setBuffer(it) }; return }
    Column(
        Modifier.fillMaxSize().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Text("CarpioTV", fontSize = 48.sp, fontWeight = FontWeight.Bold, color = Accent)
        Text("v${BuildConfig.VERSION_NAME} · Modo receptor", color = Color.Gray)
        Spacer(Modifier.height(32.dp))
        Text("Esperando un canal desde el móvil…", fontSize = 24.sp)
        Spacer(Modifier.height(12.dp))
        Text("En el móvil: abre un canal y pulsa el botón Enviar a TV.", color = Color.Gray)
        Text("IP de esta TV: ${localIp(act) ?: "?"}  (puerto $RECEIVER_PORT)", color = Color.Gray)
        Spacer(Modifier.height(32.dp))
        Button(openLists) { Text("Volver a mis listas") }
    }
}
