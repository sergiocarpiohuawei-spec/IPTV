package com.carpio.tv.ui

import android.view.KeyEvent as AKey
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.carpio.tv.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Borde rojo en el elemento que tiene el foco del mando. Ponerlo antes de clickable. */
fun Modifier.tvFocus(): Modifier = composed {
    var f by remember { mutableStateOf(false) }
    this.onFocusChanged { f = it.isFocused }
        .border(if (f) 3.dp else 0.dp, if (f) Accent else Color.Transparent, RoundedCornerShape(8.dp))
}

/**
 * Reproductor para la tele, a pantalla completa y con el mando:
 * arriba/abajo = canal anterior/siguiente, OK = info, izquierda/derecha = relación de aspecto.
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPlayer(ctl: PlayerController, onBuffer: (Int) -> Unit = {}) {
    var opts by remember { mutableStateOf(false) }
    var mode by remember { mutableIntStateOf(ctl.defaultAspect) }
    var aspectMsg by remember { mutableIntStateOf(0) }
    // Botones: 0 lista, 1 pausa, 2 opciones
    var sel by remember { mutableIntStateOf(1) }
    var panel by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { delay(2500); toast = null } }
    fun act(i: Int) {
        when (i) {
            0 -> panel = true
            1 -> ctl.togglePause()
            2 -> opts = true
        }
    }
    var showAspect by remember { mutableStateOf(false) }
    LaunchedEffect(aspectMsg) { if (aspectMsg > 0) { showAspect = true; delay(1500); showAspect = false } }
    if (opts) PlayerOptionsDialog(ctl, onBuffer, mode, tvModes.map { it.first }, { mode = it; aspectMsg++ }) { opts = false }
    var info by remember { mutableIntStateOf(0) } // se incrementa para mostrar la info unos segundos
    var showInfo by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(opts, panel) { if (!opts && !panel) runCatching { focus.requestFocus() } }
    LaunchedEffect(info, ctl.current, opts) { showInfo = true; delay(6000); if (!opts) showInfo = false }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (panel) return@onKeyEvent false
                val wasHidden = !showInfo
                info++ // cualquier tecla muestra la barra con el engranaje
                when (e.nativeKeyEvent.keyCode) {
                    AKey.KEYCODE_DPAD_UP, AKey.KEYCODE_CHANNEL_UP -> { ctl.zap(-1); true }
                    AKey.KEYCODE_DPAD_DOWN, AKey.KEYCODE_CHANNEL_DOWN -> { ctl.zap(1); true }
                    AKey.KEYCODE_DPAD_LEFT -> { if (!wasHidden) sel = (sel - 1).coerceAtLeast(0); true }
                    AKey.KEYCODE_DPAD_RIGHT -> { if (!wasHidden) sel = (sel + 1).coerceAtMost(2); true }
                    AKey.KEYCODE_DPAD_CENTER, AKey.KEYCODE_ENTER -> { if (!wasHidden && e.nativeKeyEvent.repeatCount == 0) act(sel); true }
                    AKey.KEYCODE_MEDIA_PLAY_PAUSE, AKey.KEYCODE_MEDIA_PAUSE, AKey.KEYCODE_MEDIA_PLAY -> { ctl.togglePause(); true }
                    AKey.KEYCODE_MENU -> { opts = true; true }
                    else -> false
                }
            }
    ) {
        AndroidView(
            factory = { c -> PlayerView(c).apply { useController = false; keepScreenOn = true; isFocusable = false } },
            update = {
                if (it.player !== ctl.player) it.player = ctl.player
                it.resizeMode = tvModes[mode].second
            },
            modifier = tvModes[mode].third?.let { r ->
                Modifier.align(Alignment.Center).fillMaxHeight().aspectRatio(r, matchHeightConstraintsFirst = true)
            } ?: Modifier.fillMaxSize()
        )
        if (showAspect) Text(
            "Aspecto: ${tvModes[mode].first}", color = Color.White, fontSize = 34.sp,
            modifier = Modifier.align(Alignment.Center).background(Color(0xCC1C1F27), RoundedCornerShape(16.dp))
                .border(2.dp, Accent, RoundedCornerShape(16.dp)).padding(horizontal = 32.dp, vertical = 18.dp)
        )
        if (showInfo) Column(
            Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0xAA000000)).padding(24.dp)
        ) {
            Text(ctl.current?.name ?: "", color = Color.White, fontSize = 28.sp)
            EpgInfo(ctl.current?.url, Modifier.padding(vertical = 6.dp), 18.sp)
            Text(
                "▲▼ cambiar canal   ◀▶ elegir botón   OK pulsar   ATRÁS salir",
                color = Color.LightGray, fontSize = 16.sp
            )
            var t by remember { mutableStateOf(ctl.techInfo()) }
            LaunchedEffect(Unit) { while (true) { t = ctl.techInfo(); delay(1000) } }
            Text(t, color = Color.LightGray, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (showInfo && !opts) Row(
            Modifier.align(Alignment.BottomEnd).padding(32.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            listOf(
                Icons.Default.List,
                if (ctl.paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                Icons.Default.Settings
            ).forEachIndexed { i, ic ->
                Box(
                    Modifier.background(Color(0xCC1C1F27), RoundedCornerShape(40.dp))
                        .border(3.dp, if (sel == i) Accent else Color(0x55FFFFFF), RoundedCornerShape(40.dp))
                        .padding(10.dp)
                ) { Icon(ic, null, tint = Color.White, modifier = Modifier.size(33.dp)) }
            }
        }
        if (ctl.paused) PausedBadge(ctl, Modifier.align(Alignment.Center))
        if (panel) {
            BackHandler { panel = false }
            ChannelPanel(ctl, Modifier.align(Alignment.CenterStart).fillMaxHeight().width(380.dp),
                onPick = { ctl.play(it, ctl.channels); panel = false }, onClose = { panel = false })
        }
        toast?.let { Text(it, color = Color.White, fontSize = 20.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 120.dp)
            .background(Color(0xCC1C1F27), RoundedCornerShape(8.dp)).padding(16.dp)) }
        ctl.status?.let {
            Text(it, color = Color.White, fontSize = 20.sp,
                modifier = Modifier.align(Alignment.Center).background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(16.dp))
        }
    }
}

/** Móvil: busca un CarpioTV en la wifi y le envía todas las listas. */
@Composable
fun SendListsDialog(lists: List<Playlist>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val targets = remember { mutableStateListOf<CastTarget.Carpio>() }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        val d = CastDiscovery(ctx) { t -> if (t is CastTarget.Carpio && targets.none { it.key == t.key }) targets += t }
        d.start(); onDispose { d.stop() }
    }
    fun send(t: CastTarget.Carpio) {
        busy = true; msg = null
        scope.launch {
            val db = (ctx.applicationContext as com.carpio.tv.App).db
            msg = runCatching { sendLists(t, lists, db) }
                .fold({ f -> "Enviadas ${lists.size} listas" + (if (f > 0) " y $f favoritas" else "") + " a ${t.name}" }, { "Error: ${it.message}" })
            busy = false
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Enviar listas a la TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Abre CarpioTV en la tele (misma wifi). Se copian las ${lists.size} listas con sus contraseñas y tus pelis y series favoritas.",
                    style = MaterialTheme.typography.bodySmall)
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                else {
                    if (targets.isEmpty()) Text("Buscando teles con CarpioTV…", color = Color.Gray)
                    targets.forEach { t ->
                        ListItem(headlineContent = { Text(t.name) },
                            leadingContent = { Icon(Icons.Default.Tv, null, tint = Accent) },
                            modifier = Modifier.clickable { send(t) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(ip, { ip = it }, singleLine = true,
                            placeholder = { Text("IP de la tele") }, modifier = Modifier.weight(1f))
                        TextButton({ send(CastTarget.Carpio("TV ${ip.trim()}", ip.trim(), RECEIVER_PORT)) },
                            enabled = ip.isNotBlank()) { Text("Enviar") }
                    }
                }
                msg?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Cerrar") } }
    )
}

/** Modos de aspecto de la tele: nombre, modo de PlayerView y proporción forzada (o null). */
val tvModes = listOf(
    Triple("Ajustar", AspectRatioFrameLayout.RESIZE_MODE_FIT, null),
    Triple("Rellenar (estirar)", AspectRatioFrameLayout.RESIZE_MODE_FILL, null),
    Triple("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM, null),
    Triple("4:3", AspectRatioFrameLayout.RESIZE_MODE_FILL, 4f / 3f),
    Triple("16:9", AspectRatioFrameLayout.RESIZE_MODE_FILL, 16f / 9f),
)

/** Aviso de pausa con los segundos de buffer acumulados. */
@Composable
fun PausedBadge(ctl: PlayerController, modifier: Modifier) {
    var secs by remember { mutableStateOf(0.0) }
    LaunchedEffect(Unit) {
        while (true) {
            secs = (ctl.player.bufferedPosition - ctl.player.currentPosition).coerceAtLeast(0) / 1000.0
            delay(500)
        }
    }
    Column(
        modifier.background(Color(0xCC1C1F27), RoundedCornerShape(16.dp)).padding(horizontal = 28.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("⏸ Pausa", color = Color.White, fontSize = 30.sp)
        Text("Buffer cargado: ${"%.0f".format(secs)} s de ${ctl.bufferSeconds} s", color = Color.LightGray, fontSize = 18.sp)
    }
}

/** Mantener pulsado OK en el mando: lanza [onLong] y evita el clic normal al soltar. */
fun Modifier.tvLongPress(onLong: () -> Unit): Modifier = composed {
    var fired by remember { mutableStateOf(false) }
    onPreviewKeyEvent { e ->
        val k = e.nativeKeyEvent.keyCode
        if (k != AKey.KEYCODE_DPAD_CENTER && k != AKey.KEYCODE_ENTER) return@onPreviewKeyEvent false
        when (e.type) {
            KeyEventType.KeyDown -> if (e.nativeKeyEvent.repeatCount > 0) {
                if (!fired) { fired = true; onLong() }; true
            } else { fired = false; false }
            KeyEventType.KeyUp -> if (fired) { fired = false; true } else false
            else -> false
        }
    }
}
