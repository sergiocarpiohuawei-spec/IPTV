package com.carpio.tv.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.carpio.tv.App
import com.carpio.tv.MainActivity
import com.carpio.tv.data.Channel

/**
 * Multipantalla (tele): 2 o 4 canales de la carpeta a la vez.
 * Flechas = moverse entre pantallas (suena la seleccionada) · OK = elegir canal · ATRÁS = salir.
 */
@OptIn(UnstableApi::class)
@Composable
fun MultiScreen(act: MainActivity, app: App, channels: List<Channel>, close: () -> Unit) {
    var count by remember { mutableIntStateOf(4) }
    val ctls = remember { arrayOfNulls<PlayerController>(4) }
    val chosen = remember { mutableStateListOf<Channel?>(null, null, null, null) }
    var focused by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Int?>(null) }
    val firstFocus = remember { FocusRequester() }
    DisposableEffect(Unit) {
        val prevStop = act.stopPlayback; val prevResume = act.resumePlayback
        act.stopPlayback = { ctls.forEach { it?.suspendPlayback() } }
        act.resumePlayback = { ctls.forEach { it?.resumePlayback() } }
        onDispose { act.stopPlayback = prevStop; act.resumePlayback = prevResume; ctls.forEach { it?.release() } }
    }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    // Solo suena la pantalla seleccionada
    LaunchedEffect(focused, chosen.toList()) { ctls.forEachIndexed { i, c -> c?.setAudible(i == focused) } }
    LaunchedEffect(count) {
        for (i in count until 4) { ctls[i]?.release(); ctls[i] = null; chosen[i] = null }
        if (focused >= count) focused = 0
    }

    fun choose(i: Int, ch: Channel) {
        val c = ctls[i] ?: PlayerController(act, app.prefs.bufferSeconds.coerceAtMost(10), screens = 4).also { ctls[i] = it }
        c.play(ch, emptyList())
        chosen[i] = ch
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppBrand()
            Text("   Multipantalla · flechas: moverse · OK: elegir canal · ATRÁS: salir",
                color = Color.LightGray, modifier = Modifier.weight(1f))
            TextButton({ count = if (count == 4) 2 else 4 }, Modifier.tvFocus()) {
                Text(if (count == 4) "Ver 2 pantallas" else "Ver 4 pantallas")
            }
        }
        val rows = if (count == 4) listOf(listOf(0, 1), listOf(2, 3)) else listOf(listOf(0, 1))
        Column(Modifier.fillMaxSize()) {
            rows.forEach { row ->
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    row.forEach { i ->
                        var isF by remember { mutableStateOf(false) }
                        Box(
                            Modifier.weight(1f).fillMaxHeight().padding(4.dp)
                                .border(3.dp, if (isF) Accent else Color(0xFF2A2D35))
                                .let { if (i == 0) it.focusRequester(firstFocus) else it }
                                .onFocusChanged { isF = it.isFocused; if (it.isFocused) focused = i }
                                .focusable()
                                .onKeyEvent { e ->
                                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 &&
                                        (e.key == Key.DirectionCenter || e.key == Key.Enter)) { picking = i; true } else false
                                }
                                .clickable { picking = i }
                        ) {
                            val c = ctls[i]
                            if (chosen[i] != null && c != null) {
                                AndroidView(
                                    factory = { ctx -> PlayerView(ctx).apply { useController = false; isFocusable = false; keepScreenOn = true } },
                                    update = {
                                        if (it.player !== c.player) it.player = c.player
                                        it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    },
                                    modifier = Modifier.fillMaxSize().padding(3.dp)
                                )
                                Text(chosen[i]!!.name + if (i == focused) "  🔊" else "",
                                    color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(6.dp))
                                c.status?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center)) }
                            } else Text("Pulsa OK para elegir canal", color = Color.Gray, modifier = Modifier.align(Alignment.Center))
                        }
                    }
                }
            }
        }
    }

    picking?.let { i ->
        Dialog(onDismissRequest = { picking = null }) {
            Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxHeight(0.85f).fillMaxWidth(0.6f)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Canal para la pantalla ${i + 1}", style = MaterialTheme.typography.titleMedium)
                    LazyColumn {
                        items(channels, key = { it.id }) { ch ->
                            ListItem(
                                headlineContent = { Text(ch.name, maxLines = 1) },
                                modifier = Modifier.tvFocus().clickable { choose(i, ch); picking = null }
                            )
                        }
                    }
                }
            }
        }
    }
}
