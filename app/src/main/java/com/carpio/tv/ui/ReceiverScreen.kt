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
import com.carpio.tv.data.ReceiverServer
import com.carpio.tv.data.localIp

/** Pantalla del Fire TV: espera a que el móvil le envíe un canal y lo reproduce a pantalla completa. */
@Composable
fun ReceiverScreen(act: MainActivity, app: App, openLists: () -> Unit) {
    val ctl = remember { PlayerController(act, app.prefs.bufferSeconds, app.prefs.aspectMode) }
    DisposableEffect(Unit) {
        val srv = ReceiverServer(act) { cmd, url, name ->
            if (cmd == "play" && url != null) ctl.play(Channel(0, 0, "", name ?: "", null, url, 0), emptyList())
            else ctl.stop()
        }
        runCatching { srv.start() }
        onDispose { srv.stop(); ctl.release() }
    }
    BackHandler(ctl.current != null) { ctl.stop() }
    if (ctl.current != null) {
        PlayerBox(ctl, Modifier.fillMaxSize(), full = true, onBack = { ctl.stop() }, onBuffer = { app.prefs.bufferSeconds = it; ctl.setBuffer(it) })
        return
    }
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
        Button(openLists) { Text("Usar CarpioTV aquí con mis listas") }
    }
}
