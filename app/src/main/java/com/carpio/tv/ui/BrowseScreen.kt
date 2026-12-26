package com.carpio.tv.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.input.key.onPreviewKeyEvent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.carpio.tv.App
import com.carpio.tv.MainActivity
import com.carpio.tv.data.Channel
import com.carpio.tv.data.Playlist
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun BrowseScreen(act: MainActivity, app: App, id: Long, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val dao = app.db.channels()
    var playlist by remember { mutableStateOf<Playlist?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var folder by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    // Estado de las listas fuera de la pantalla completa, para volver al mismo sitio
    val folderListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val channelListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val playingFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val ctl = remember { PlayerController(act, app.prefs.bufferSeconds, app.prefs.aspectMode) }
    DisposableEffect(Unit) {
        val stop = { if (app.isTv) ctl.suspendPlayback() else ctl.stop() }
        val resume = { ctl.resumePlayback() }
        act.stopPlayback = stop; act.resumePlayback = resume
        onDispose {
            // Solo si no los ha cambiado ya la pantalla siguiente
            if (act.stopPlayback === stop) { act.playing = false; act.stopPlayback = null }
            if (act.resumePlayback === resume) act.resumePlayback = null
            ctl.release()
        }
    }
    act.playing = ctl.current != null

    fun refresh(force: Boolean) = scope.launch {
        val p = app.db.playlists().get(id) ?: return@launch
        loading = true; error = null
        runCatching { app.repo.refresh(p, force) }.onFailure { error = "Error al actualizar: ${it.message}" }
        playlist = app.db.playlists().get(id)
        loading = false
    }
    LaunchedEffect(id) { playlist = app.db.playlists().get(id); refresh(false) }

    var tvFull by remember { mutableStateOf(false) }
    val folders by dao.folders(id).collectAsState(initial = emptyList())
    // Canales fijos: se resuelven por nombre contra la lista actual (tras cada actualización)
    val pinned by app.db.pinned().all(id).collectAsState(initial = emptyList())
    val resolved by produceState(emptyMap<String, List<Channel>>(), pinned, playlist?.lastUpdated) {
        value = pinned.associate { it.name to dao.byName(id, it.name, it.groupName) }
    }
    var pinTarget by remember { mutableStateOf<Channel?>(null) }
    val pinnedNames = pinned.map { it.name }.toSet()
    fun playPinned(p: com.carpio.tv.data.Pinned) {
        val cands = resolved[p.name].orEmpty()
        if (cands.isEmpty()) return
        if (app.isTv && ctl.current?.name == p.name) { tvFull = true; return }
        ctl.playWithBackups(cands, pinned.mapNotNull { resolved[it.name]?.firstOrNull() })
    }
    pinTarget?.let { ch ->
        val isPinned = ch.name in pinnedNames
        // Mando: el OK que abrió el diálogo sigue pulsado; se ignora hasta soltarlo para no cerrarlo sin querer
        var armed by remember(ch) { mutableStateOf(false) }
        val okFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(ch) { kotlinx.coroutines.delay(150); runCatching { okFocus.requestFocus() }; kotlinx.coroutines.delay(1200); armed = true }
        val guard = Modifier.onPreviewKeyEvent { e ->
            val k = e.nativeKeyEvent.keyCode
            if (k != android.view.KeyEvent.KEYCODE_DPAD_CENTER && k != android.view.KeyEvent.KEYCODE_ENTER) false
            else if (armed) false
            else { if (e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_UP) armed = true; true }
        }
        AlertDialog(
            onDismissRequest = { pinTarget = null },
            title = { Text(ch.name) },
            text = { Text(if (isPinned) "¿Quitar de canales fijos?" else "¿Añadir a canales fijos? Se buscará siempre por su nombre, aunque la lista se actualice.") },
            confirmButton = {
                Button({
                    scope.launch {
                        val d = app.db.pinned()
                        if (isPinned) d.remove(id, ch.name)
                        else d.insert(com.carpio.tv.data.Pinned(playlistId = id, name = ch.name, groupName = ch.groupName, pos = d.nextPos(id)))
                    }
                    pinTarget = null
                }, guard.focusRequester(okFocus).tvFocus()) { Text(if (isPinned) "Quitar" else "Fijar") }
            },
            dismissButton = { TextButton({ pinTarget = null }, guard.tvFocus()) { Text("Cancelar", color = Color.White) } }
        )
    }
    // Busca al dejar de escribir un momento, no con cada letra
    val typed by produceState("", query) { if (query.isNotBlank()) kotlinx.coroutines.delay(250); value = query }
    val channels by remember(folder, typed) {
        val q = if (typed.isBlank()) "" else com.carpio.tv.data.globOf(typed)
        when {
            folder != null && q.isNotEmpty() -> dao.searchIn(id, folder!!, q)
            folder != null -> dao.inFolder(id, folder!!)
            q.isNotEmpty() -> dao.search(id, q)
            else -> null
        }
    }?.collectAsState(initial = emptyList()) ?: remember { mutableStateOf(emptyList<Channel>()) }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var casting by remember { mutableStateOf(false) }
    var multi by remember { mutableStateOf(false) }
    var forceFull by remember { mutableStateOf(false) }
    var forceMini by remember { mutableStateOf(false) }
    LaunchedEffect(ctl.current == null) { if (ctl.current == null) tvFull = false }
    val fullscreen = ctl.current != null && (act.inPip.value ||
        if (app.isTv) tvFull else (forceFull || (landscape && !forceMini && !app.isTablet)))
    // Tele, y tablet en horizontal: canales a la izquierda y miniatura a la derecha
    val side = app.isTv || (app.isTablet && landscape)
    val expand = { forceMini = false; forceFull = true; act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
    // Tablet: al volver se queda como esté cogida (no se fuerza el vertical, como en el móvil)
    // Volver a la lista con el canal en miniatura
    val shrink = { forceFull = false; forceMini = true
        act.requestedOrientation = if (app.isTablet) ActivityInfo.SCREEN_ORIENTATION_SENSOR else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
    LaunchedEffect(ctl.current) { if (ctl.current == null) { forceFull = false; forceMini = false; act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR } }
    DisposableEffect(Unit) { onDispose { act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR } }

    // Barras del sistema ocultas en pantalla completa
    LaunchedEffect(fullscreen) {
        val w = act.window
        val c = WindowCompat.getInsetsController(w, w.decorView)
        if (fullscreen) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
    }

    BackHandler {
        when {
            app.isTv && fullscreen -> tvFull = false
            ctl.current != null && fullscreen -> shrink()
            searching -> { searching = false; query = "" }
            folder != null -> folder = null
            ctl.current != null -> ctl.stop()
            else -> back()
        }
    }

    if (casting) ctl.current?.let { ch ->
        CastDialog(ch, onDismiss = { casting = false }, onSent = { casting = false; ctl.stop() })
    }

    // La miniatura arranca antes; es el mismo reproductor en los dos tamaños
    LaunchedEffect(fullscreen) { ctl.usePreview(!fullscreen) }

    if (multi) {
        BackHandler { multi = false }
        LaunchedEffect(Unit) { ctl.stop() }
        MultiScreen(act, app, channels) { multi = false }
        return
    }
    if (fullscreen && app.isTv) { TvPlayer(ctl) { app.prefs.bufferSeconds = it; ctl.setBuffer(it) }; return }
    if (fullscreen) {
        PlayerBox(onCast = { casting = true }, ctl = ctl, modifier = Modifier.fillMaxSize(), full = !act.inPip.value, onBack = shrink, onBuffer = { app.prefs.bufferSeconds = it; ctl.setBuffer(it) })
        return
    }

    Scaffold(topBar = {
        TopAppBar(
            title = {},
            navigationIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Tocar el logo: volver al menú TV / Pelis / Series
                    AppBrand(onClick = back)
                    IconButton({
                        when { searching -> { searching = false; query = "" }; folder != null -> folder = null; else -> back() }
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                }
            },
            actions = {
                if (ctl.current != null) IconButton({ casting = true }) { Icon(Icons.Default.Cast, "Enviar a TV") }
                if (app.isTv && folder != null) IconButton({ multi = true }) { Icon(Icons.Default.GridView, "Multipantalla") }
                IconButton({ if (searching) { searching = false; query = "" } else searching = true }) {
                    Icon(Icons.Default.Search, "Buscar", tint = if (searching) Accent else LocalContentColor.current)
                }
                IconButton({ refresh(true) }, enabled = !loading) { Icon(Icons.Default.Refresh, "Actualizar") }
            }
        )
    }) { pad ->
      Column(Modifier.padding(pad).fillMaxSize()) {
      // Ruta de carpetas en una fila fina
      Text(
          listOfNotNull(playlist?.name, folder).joinToString("  ›  "),
          maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = Color(0xFFA0A0A0),
          modifier = Modifier.fillMaxWidth().background(Color(0xFF16181E)).padding(horizontal = 12.dp, vertical = 3.dp)
      )
      Box(Modifier.fillMaxWidth().height(2.dp).background(Accent))
      // Buscador en su propia fila, a todo el ancho
      val firstChFocus = remember { androidx.compose.ui.focus.FocusRequester() }
      val fm = androidx.compose.ui.platform.LocalFocusManager.current
      fun toChannels() { if (runCatching { firstChFocus.requestFocus() }.isFailure) fm.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }
      if (searching) {
          val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
          LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
          TextField(
              query, { query = it }, singleLine = true,
              textStyle = LocalTextStyle.current.copy(fontSize = 15.sp),
              placeholder = { Text(if (folder != null) "Buscar en $folder…" else "Buscar en toda la lista…", fontSize = 15.sp,
                  maxLines = 1, overflow = TextOverflow.Ellipsis) },
              leadingIcon = { Icon(Icons.Default.Search, null) },
              trailingIcon = { IconButton({ searching = false; query = "" }) { Icon(Icons.Default.Close, "Cerrar búsqueda") } },
              colors = TextFieldDefaults.colors(
                  focusedContainerColor = Color(0xFF22252D), unfocusedContainerColor = Color(0xFF22252D),
                  focusedIndicatorColor = Accent
              ),
              modifier = Modifier.fillMaxWidth().focusRequester(searchFocus).onPreviewKeyEvent { e ->
                  // Con el mando: ▼ baja a los canales encontrados
                  if (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) { toChannels(); true } else false
              },
              keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
              keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { scope.launch { kotlinx.coroutines.delay(200); toChannels() } })
          )
      }
      CastBar()
      Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (ctl.current != null && !side) PlayerBox(ctl, Modifier.fillMaxWidth().aspectRatio(16f / 9f), full = false, onExpand = expand)
            if (ctl.current != null && !side) EpgInfo(ctl.current?.url, Modifier.padding(horizontal = 12.dp, vertical = 5.dp), 13.sp, next = false)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = Accent, modifier = Modifier.padding(12.dp)) }
            val showChannels = folder != null || query.isNotBlank()
            // Al volver de pantalla completa: canal en reproducción visible y seleccionado
            LaunchedEffect(fullscreen, showChannels) {
                if (!fullscreen && showChannels) {
                    val idx = channels.indexOfFirst { it.id == ctl.current?.id }
                    if (idx >= 0) {
                        channelListState.scrollToItem(idx, -200)
                        kotlinx.coroutines.delay(100)
                        runCatching { playingFocus.requestFocus() }
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize(), state = if (showChannels) channelListState else folderListState) {
                if (!showChannels) {
                    if (!app.isTv && pinned.isNotEmpty()) item {
                        PinnedStrip(pinned, resolved, ctl.current?.name, horizontal = true,
                            onClick = { playPinned(it) }, onLong = { p -> resolved[p.name]?.firstOrNull()?.let { pinTarget = it } ?: scope.launch { app.db.pinned().remove(id, p.name) } })
                    }
                    if (folders.isEmpty() && !loading) item {
                        Text("No hay canales. Pulsa actualizar.", Modifier.padding(16.dp), color = Color.Gray)
                    }
                    items(folders, key = { it.groupName }) { f ->
                        ListItem(
                            headlineContent = { Text(f.groupName) },
                            supportingContent = { Text("${f.count} canales") },
                            leadingContent = { Icon(Icons.Default.Folder, null, tint = Accent) },
                            modifier = Modifier.tvFocus().clickable { folder = f.groupName }
                        )
                    }
                } else {
                    items(channels, key = { it.id }) { ch ->
                        val sel = ctl.current?.id == ch.id
                        ListItem(
                            headlineContent = { Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = if (folder == null) ({ Text(ch.groupName, maxLines = 1) }) else null,
                            leadingContent = { Logo(ch.logo) },
                            colors = ListItemDefaults.colors(
                                containerColor = if (sel) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent
                            ),
                            trailingContent = if (ch.name in pinnedNames) ({ Icon(Icons.Default.PushPin, "Fijo", tint = Accent, modifier = Modifier.size(18.dp)) }) else null,
                            modifier = Modifier.let { if (sel) it.focusRequester(playingFocus) else it }
                                .let { if (ch.id == channels.firstOrNull()?.id) it.focusRequester(firstChFocus) else it }.tvFocus()
                                .tvLongPress { pinTarget = ch }
                                .combinedClickable(onLongClick = { pinTarget = ch }) {
                                // Tele: 1.er OK = miniatura, 2.º OK sobre el mismo canal = pantalla completa
                                if (app.isTv && ctl.current?.id == ch.id) tvFull = true
                                else if (app.isTablet && ctl.current?.id == ch.id) expand()
                                else ctl.play(ch, channels)
                            }
                        )
                    }
                }
            }
        }
        // Tele: miniatura a la derecha de la lista
        // Se puede seleccionar con ▶ y OK la pone a pantalla completa (para volver a lo que se ve tras mirar otros canales)
        if (ctl.current != null && side) Column(Modifier.weight(0.8f).padding(12.dp)) {
            var pf by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                .onFocusChanged { pf = it.isFocused }
                .border(if (pf) 4.dp else 0.dp, if (pf) Color.White else Color.Transparent, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .clickable { if (app.isTv) tvFull = true else expand() }) {
                PlayerBox(ctl, Modifier.fillMaxSize(), full = false, onExpand = { if (!app.isTv) expand() })
                if (pf) Text("⛶ OK = pantalla completa", Modifier.align(Alignment.BottomEnd).padding(10.dp)
                    .background(Accent, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                    color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 14.sp)
            }
            Text(ctl.current?.name ?: "", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
            EpgInfo(ctl.current?.url, Modifier.padding(vertical = 4.dp))
            Text(if (!app.isTv) "Toca la imagen para verla a pantalla completa" else if (pf) "◀ volver a la lista · OK pantalla completa" else "▶ para seleccionar la imagen · OK otra vez sobre el canal = pantalla completa",
                color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
        // Tele: columna de canales fijos a la derecha
        if (app.isTv && folder == null && query.isBlank()) Column(Modifier.width(280.dp).fillMaxHeight()) {
            if (pinned.isEmpty()) Text("Canales fijos\n\nMantén pulsado OK sobre un canal para fijarlo", Modifier.padding(12.dp),
                color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            else PinnedStrip(pinned, resolved, ctl.current?.name, horizontal = false, modifier = Modifier.fillMaxSize(),
                onClick = { playPinned(it) }, onLong = { p -> resolved[p.name]?.firstOrNull()?.let { pinTarget = it } ?: scope.launch { app.db.pinned().remove(id, p.name) } })
        }
      }
      }
    }
}

@Composable
private fun Logo(url: String?, big: Boolean = false) {
    Box(
        (if (big) Modifier.size(112.dp, 72.dp) else Modifier.size(48.dp, 36.dp)).clip(RoundedCornerShape(6.dp)).background(Color(0xFF22252D)),
        contentAlignment = Alignment.Center
    ) {
        if (url != null) AsyncImage(url, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(2.dp))
        else Icon(Icons.Default.Tv, null, tint = Color.Gray)
    }
}

val resizeModes = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT to "Ajustar",
    AspectRatioFrameLayout.RESIZE_MODE_FILL to "Rellenar",
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Zoom"
)

@OptIn(UnstableApi::class)
@Composable
fun PlayerBox(
    ctl: PlayerController, modifier: Modifier, full: Boolean,
    onExpand: () -> Unit = {}, onBack: () -> Unit = {}, onBuffer: (Int) -> Unit = {},
    onCast: (() -> Unit)? = null
) {
    var mode by remember { mutableIntStateOf(ctl.defaultAspect) }
    var view by remember { mutableStateOf<PlayerView?>(null) }
    var tech by remember { mutableStateOf(false) }
    var opts by remember { mutableStateOf(false) }
    if (opts) PlayerOptionsDialog(ctl, onBuffer) { opts = false }
    var panel by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { kotlinx.coroutines.delay(2500); toast = null } }
    var controls by remember { mutableStateOf(false) }
    var touch by remember { mutableIntStateOf(0) }
    // Los controles se ocultan solos a los 4 s (salvo en pausa)
    LaunchedEffect(touch, controls, ctl.paused) { if (controls && !ctl.paused) { kotlinx.coroutines.delay(4000); controls = false } }
    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    keepScreenOn = true
                    setShowNextButton(false); setShowPreviousButton(false)
                    view = this
                }
            },
            update = {
                if (it.player !== ctl.player) it.player = ctl.player
                it.useController = false
                it.resizeMode = if (full) resizeModes[mode].first else AspectRatioFrameLayout.RESIZE_MODE_FIT
            },
            modifier = Modifier.fillMaxSize()
        )
        // Capa de gestos: deslizar vertical = cambiar canal; toque = ampliar (mini) o mostrar controles (completa)
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    var acc = 0f
                    detectVerticalDragGestures(
                        onDragStart = { acc = 0f },
                        onDragEnd = { if (acc < -120) ctl.zap(1) else if (acc > 120) ctl.zap(-1) }
                    ) { _, d -> acc += d }
                }
                .pointerInput(full) {
                    detectTapGestures {
                        if (!full) onExpand()
                        else { controls = !controls; touch++ }
                    }
                }
        )
        if (full && controls) {
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth()
                    .background(Color(0x88000000)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver a la lista", tint = Color.White) }
                Text(
                    ctl.current?.name ?: "", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                onCast?.let { IconButton(it) { Icon(Icons.Default.Cast, "Enviar a TV", tint = Color.White) } }
                IconButton({ tech = !tech }) { Icon(Icons.Default.Info, "Info técnica", tint = if (tech) Accent else Color.White) }
                VolumeControl(ctl)
                TextButton({ mode = (mode + 1) % resizeModes.size }) {
                    Icon(Icons.Default.AspectRatio, null, tint = Color.White)
                    Text(" " + resizeModes[mode].second, color = Color.White)
                }
            }
        }
        // Engranaje grande y fácil de pulsar mientras se ven los controles
        if (full && controls) Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val c = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xCC1C1F27), contentColor = Color.White)
            FilledIconButton({ ctl.togglePause() }, Modifier.size(48.dp), colors = c) {
                Icon(if (ctl.paused) Icons.Default.PlayArrow else Icons.Default.Pause, "Pausa", Modifier.size(27.dp))
            }
            FilledIconButton({ opts = true }, Modifier.size(48.dp), colors = c) {
                Icon(Icons.Default.Settings, "Opciones", Modifier.size(27.dp))
            }
        }
        if (full && ctl.paused) PausedBadge(ctl, Modifier.align(Alignment.Center))
        if (full && controls) {
            val c = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xCC1C1F27), contentColor = Color.White)
            // Izquierda: lista de canales
            FilledIconButton({ panel = true; touch++ }, Modifier.align(Alignment.CenterStart).padding(start = 24.dp).size(42.dp), colors = c) {
                Icon(Icons.Default.List, "Canales", Modifier.size(20.dp))
            }
        }
        if (full && panel) ChannelPanel(ctl, Modifier.align(Alignment.CenterStart).fillMaxHeight().width(300.dp),
            onPick = { ctl.play(it, ctl.channels); panel = false }, onClose = { panel = false })
        // Programa actual, con los controles visibles (si hay guía)
        if (full && controls && !tech) EpgInfo(ctl.current?.url, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp)
            .background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(10.dp))
        toast?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp)
            .background(Color(0xCC1C1F27), RoundedCornerShape(8.dp)).padding(12.dp)) }
        if (full && tech) TechInfoBox(ctl, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 72.dp))
        ctl.status?.let {
            Column(Modifier.align(Alignment.Center).background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(it, color = Color.White)
                // Vídeo no compatible (p. ej. MPEG-2): ofrecer abrirlo en VLC
                val cur = ctl.current
                val c = androidx.compose.ui.platform.LocalContext.current
                if (ctl.noVideo != null && cur != null && !(c.applicationContext as com.carpio.tv.App).isTv) {
                    Button({ ctl.stop(); openInVlc(c, cur.url, cur.name) }, Modifier.padding(top = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent)) { Text("Abrir en VLC") }
                }
            }
        }
    }
}

/** Botón de silencio + barra de volumen del sistema (multimedia). */
@Composable
private fun VolumeControl(ctl: PlayerController) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val am = remember { ctx.getSystemService(AudioManager::class.java) }
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var vol by remember { mutableFloatStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    IconButton({ ctl.toggleMute() }) {
        Icon(
            if (ctl.muted || vol == 0f) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
            if (ctl.muted) "Activar sonido" else "Silenciar", tint = Color.White
        )
    }
    Slider(
        value = vol,
        onValueChange = {
            vol = it
            am.setStreamVolume(AudioManager.STREAM_MUSIC, it.toInt(), 0)
            if (ctl.muted && it > 0) ctl.toggleMute()
        },
        valueRange = 0f..max.toFloat(),
        modifier = Modifier.width(140.dp)
    )
}

/** Barra de buffer (segundos), igual que la de volumen. Se aplica al soltar. */
@Composable
private fun BufferControl(ctl: PlayerController, onBuffer: (Int) -> Unit) {
    var v by remember(ctl.bufferSeconds) { mutableFloatStateOf(ctl.bufferSeconds.toFloat()) }
    Icon(Icons.Default.HourglassBottom, "Buffer", tint = Color.White)
    Text("${v.toInt()}s", color = Color.White, modifier = Modifier.width(30.dp).padding(start = 2.dp))
    Slider(
        value = v, onValueChange = { v = it },
        onValueChangeFinished = { onBuffer(v.toInt()) },
        valueRange = 1f..60f, steps = 58,
        modifier = Modifier.width(140.dp)
    )
}

/** Caja con la info técnica; se refresca cada segundo. */
@Composable
fun TechInfoBox(ctl: PlayerController, modifier: Modifier) {
    var txt by remember { mutableStateOf(ctl.techInfo()) }
    LaunchedEffect(ctl.player, ctl.current) { while (true) { txt = ctl.techInfo(); kotlinx.coroutines.delay(1000) } }
    Text(txt, color = Color.White, style = MaterialTheme.typography.bodySmall,
        modifier = modifier.background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(10.dp))
}

/** Ventana de opciones del reproductor (engranaje): buffer. Usable con dedo y con mando. */
@Composable
fun PlayerOptionsDialog(
    ctl: PlayerController, onBuffer: (Int) -> Unit,
    aspect: Int? = null, aspectNames: List<String> = emptyList(), onAspect: (Int) -> Unit = {},
    close: () -> Unit
) {
    var asp by remember { mutableStateOf(aspect) }
    var sec by remember { mutableStateOf<String?>(null) }
    val first = remember { androidx.compose.ui.focus.FocusRequester() }
    var v by remember { mutableIntStateOf(ctl.bufferSeconds) }
    fun set(x: Int) { v = x.coerceIn(1, 60) }
    val ctxV = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = close,
        icon = { Icon(Icons.Default.Settings, null) },
        title = { Text("Opciones de reproducción") },
        text = {
            // Sin oscurecer el fondo: se ve el canal mientras se navega
            val view = androidx.compose.ui.platform.LocalView.current
            LaunchedEffect(Unit) { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f) }
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sec != null) TextButton({ sec = null }, Modifier.tvFocus(), colors = whiteBtn()) { Text("‹  Atrás") }
                when (sec) {
                    null -> {
                        val items = buildList {
                            add("Buffer" to "${v} s")
                            if (asp != null && aspectNames.isNotEmpty()) add("Imagen" to aspectNames.getOrElse(asp ?: 0) { "" })
                            add("Audio" to "Pistas del canal")
                            if (!(ctxV.applicationContext as com.carpio.tv.App).isTv) add("Abrir en VLC" to "Para canales que salen en negro")
                            add("Radio" to if (ctl.radio.on) "${com.carpio.tv.data.Prefs.radioName(ctl.radio.url)} activa" else com.carpio.tv.data.Prefs.RADIOS.joinToString(" · ") { it.first })
                        }
                        items.forEachIndexed { i, (t, sub) ->
                            ListItem(
                                headlineContent = { Text(t, color = Color.White) },
                                supportingContent = { Text(sub, color = Color.Gray) },
                                trailingContent = { Text("›", color = Color.White, fontSize = 22.sp) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.let { if (i == 0) it.focusRequester(first) else it }.tvFocus().clickable {
                                    if (t == "Abrir en VLC") ctl.current?.let { c -> ctl.stop(); openInVlc(ctxV, c.url, c.name); close() } else sec = t
                                }
                            )
                        }
                        LaunchedEffect(Unit) { kotlinx.coroutines.delay(100); runCatching { first.requestFocus() } }
                    }
                    "Buffer" -> {
                Text("Buffer: $v segundos", style = MaterialTheme.typography.titleMedium)
                Text("Más buffer = menos cortes, pero tarda más en arrancar.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton({ set(v - 1) }, Modifier.tvFocus(), colors = whiteBtn()) { Text("−") }
                    OutlinedButton({ set(v + 1) }, Modifier.tvFocus(), colors = whiteBtn()) { Text("+") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(3, 10, 30, 60).forEach { x ->
                        TextButton({ set(x) },
                            Modifier.tvFocus().background(if (v == x) Accent.copy(alpha = 0.25f) else Color.Transparent, RoundedCornerShape(8.dp)),
                            colors = whiteBtn()) { Text("${x}s") }
                    }
                }
                    }
                    "Imagen" -> {
                if (asp != null && aspectNames.isNotEmpty()) {
                    Text("Relación de aspecto", style = MaterialTheme.typography.titleMedium)
                    // Una sola fila: abajo salta a la siguiente sección, derecha/izquierda cambia de modo
                    Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        aspectNames.forEachIndexed { i, n ->
                            TextButton({ asp = i; onAspect(i) },
                                Modifier.tvFocus().background(if (asp == i) Accent.copy(alpha = 0.25f) else Color.Transparent, RoundedCornerShape(8.dp)),
                                colors = whiteBtn()) { Text(n) }
                        }
                    }
                }
                    }
                    "Audio" -> AudioTrackSection(ctl)
                    "Radio" -> RadioSection(ctl)
                }
            }
        },
        confirmButton = {
            Button({ if (v != ctl.bufferSeconds) onBuffer(v); close() }, Modifier.tvFocus()) { Text("OK") }
        },
        dismissButton = { TextButton(close, Modifier.tvFocus(), colors = whiteBtn()) { Text("Cancelar") } },
        containerColor = Color(0xB31C1F27), iconContentColor = Accent,
        titleContentColor = Color.White, textContentColor = Color(0xFFDDDDDD)
    )
}

@Composable
internal fun whiteBtn() = ButtonDefaults.textButtonColors(contentColor = Color.White)

/** Lista de pistas de audio del canal; la elegida se aplica al momento. */
@Composable
private fun AudioTrackSection(ctl: PlayerController) {
    var tracks by remember { mutableStateOf(ctl.audioTracks()) }
    Text("Pista de audio", style = MaterialTheme.typography.titleMedium)
    if (tracks.isEmpty()) Text("Este canal no tiene pistas de audio reconocibles.", style = MaterialTheme.typography.bodySmall)
    else if (tracks.size == 1) Text("Solo hay una: ${tracks[0].label}", style = MaterialTheme.typography.bodySmall)
    else tracks.forEach { t ->
        Row(
            Modifier.fillMaxWidth().tvFocus().clickable { ctl.selectAudio(t); tracks = tracks.map { it.copy(selected = it === t) } }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(t.selected, null, colors = RadioButtonDefaults.colors(selectedColor = Accent))
            Text(t.label, color = Color.White)
        }
    }
}

/** Canales fijos: fila deslizable (móvil) o columna (tele). */
@kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PinnedStrip(
    pinned: List<com.carpio.tv.data.Pinned>, resolved: Map<String, List<Channel>>, playingName: String?,
    horizontal: Boolean, modifier: Modifier = Modifier,
    onClick: (com.carpio.tv.data.Pinned) -> Unit, onLong: (com.carpio.tv.data.Pinned) -> Unit
) {
    // Tablet: logo y nombre más grandes, para leerlos de lejos
    val big = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.carpio.tv.App).isTablet
    @Composable
    fun Tile(p: com.carpio.tv.data.Pinned) {
        val ch = resolved[p.name]?.firstOrNull()
        val playing = p.name == playingName
        val m = Modifier.tvFocus().tvLongPress { onLong(p) }.combinedClickable(onLongClick = { onLong(p) }) { onClick(p) }
            .alpha(if (ch == null) 0.4f else 1f)
            .background(if (playing) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent, RoundedCornerShape(8.dp))
            .padding(6.dp)
        if (horizontal) Column(Modifier.width(if (big) 160.dp else 80.dp).then(m), horizontalAlignment = Alignment.CenterHorizontally) {
            Logo(ch?.logo, big)
            if (big) Text(p.name, Modifier.padding(top = 6.dp), fontSize = 17.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            else Text(p.name, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (ch == null) Text("no disponible", fontSize = if (big) 13.sp else 10.sp, color = Accent)
        } else Row(m.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Logo(ch?.logo)
            Column(Modifier.padding(start = 10.dp)) {
                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (ch == null) Text("no disponible", fontSize = 11.sp, color = Accent)
                else if ((resolved[p.name]?.size ?: 0) > 1) Text("${resolved[p.name]!!.size} fuentes", fontSize = 11.sp, color = Color.Gray)
            }
        }
    }
    Column(modifier.background(Color(0xFF16181E))) {
        Row(Modifier.padding(start = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PushPin, null, tint = Accent, modifier = Modifier.size(if (big) 18.dp else 14.dp))
            Text(" Canales fijos", fontSize = if (big) 15.sp else 12.sp, color = Color(0xFFA0A0A0))
        }
        if (horizontal) androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) { items(pinned, key = { it.id }) { Tile(it) } }
        else LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(pinned, key = { it.id }) { Tile(it) }
        }
        if (horizontal) HorizontalDivider()
    }
}

@Composable
fun RadioSection(ctl: PlayerController) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.carpio.tv.App
    val prefs = app.prefs
    val r = ctl.radio
    // Emisora elegida (la activa, o la última usada) y su desfase propio
    var station by remember { mutableStateOf(if (r.on) r.url else prefs.radioUrl) }
    var ms by remember(station) { mutableIntStateOf(prefs.radioDelay(station)) }
    var secs by remember(station) { mutableStateOf(fmtSecs(ms)) }
    fun apply(x: Int) { ms = x; secs = fmtSecs(x); prefs.setRadioDelay(station, x); if (r.on && r.url == station) r.setDelay(x) }
    Text("Audio de la radio en lugar del canal", style = MaterialTheme.typography.titleMedium)
    // Una fila por emisora: pulsar activa esa (y apaga la otra); pulsar la activa la apaga
    com.carpio.tv.data.Prefs.RADIOS.forEach { (name, url) ->
        val active = r.on && r.url == url
        Row(Modifier.fillMaxWidth().tvFocus().clickable {
            station = url; prefs.radioUrl = url
            if (active) ctl.useRadio(false, url, 0) else ctl.useRadio(true, url, prefs.radioDelay(url))
        }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), color = if (station == url) Color.White else Color.Gray)
            Switch(active, null)
        }
    }
    Text("Desfase de ${com.carpio.tv.data.Prefs.radioName(station)}", color = Color.White, fontSize = 14.sp)
    Text("Desfase (derecha = radio más tarde, izquierda = más pronto)", style = MaterialTheme.typography.bodySmall)
    // Barra: −10 s a +60 s en pasos de 0,5 s. Con el mando: ◀ ▶ sobre la barra.
    var drag by remember { mutableFloatStateOf(ms / 1000f) }
    LaunchedEffect(ms) { drag = ms / 1000f }
    var pending by remember { mutableStateOf<Int?>(null) }
    // Con el mando se aplica al dejar de pulsar un momento (no a cada paso)
    LaunchedEffect(pending) { pending?.let { kotlinx.coroutines.delay(600); apply(it); pending = null } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("−10", color = Color.Gray, fontSize = 12.sp)
        Slider(
            value = drag,
            onValueChange = { drag = (Math.round(it * 2) / 2f) },
            onValueChangeFinished = { apply((drag * 1000).toInt()) },
            valueRange = -10f..60f,
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp).tvFocus().onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent.keyCode
                val step = when (k) { android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -0.5f; android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 0.5f; else -> return@onPreviewKeyEvent false }
                if (e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) {
                    drag = (drag + step).coerceIn(-10f, 60f); secs = fmtSecs((drag * 1000).toInt()); pending = (drag * 1000).toInt()
                }
                true
            },
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent)
        )
        Text("+60", color = Color.Gray, fontSize = 12.sp)
    }
    Text("${fmtSecs((drag * 1000).toInt())} s", Modifier.fillMaxWidth(), color = Color.White,
        style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (!app.isTv) OutlinedTextField(secs, { secs = it.filter { c -> c.isDigit() || c in "-.," } }, Modifier.width(140.dp),
        singleLine = true, label = { Text("Segundos") })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!app.isTv) Button({ apply(((secs.replace(',', '.').toFloatOrNull() ?: 0f) * 1000).toInt()) }, Modifier.tvFocus()) { Text("Aplicar") }
        TextButton({ apply(0) }, Modifier.tvFocus(), colors = whiteBtn()) { Text("Poner a 0") }
    }
    if (r.on && r.url == station && r.delayMs != ms) Text("Aplicado: ${fmtSecs(r.delayMs)} s (límite de la emisora)", style = MaterialTheme.typography.bodySmall)
    if (!station.endsWith(".m3u8")) Text("Esta emisora solo admite retrasar (valores positivos).", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
}

private fun fmtSecs(ms: Int) = if (ms % 1000 == 0) "${ms / 1000}" else "%.1f".format(ms / 1000f).replace('.', ',')
