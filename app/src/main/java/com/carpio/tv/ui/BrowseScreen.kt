package com.carpio.tv.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
@kotlin.OptIn(ExperimentalMaterial3Api::class)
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
    val ctl = remember { PlayerController(act, app.prefs.bufferSeconds) }
    DisposableEffect(Unit) { onDispose { act.playing = false; ctl.release() } }
    act.playing = ctl.current != null

    fun refresh() = scope.launch {
        val p = app.db.playlists().get(id) ?: return@launch
        loading = true; error = null
        runCatching { app.repo.refresh(p) }.onFailure { error = "Error al actualizar: ${it.message}" }
        playlist = app.db.playlists().get(id)
        loading = false
    }
    LaunchedEffect(id) { playlist = app.db.playlists().get(id); refresh() }

    val folders by dao.folders(id).collectAsState(initial = emptyList())
    val channels by remember(folder, query) {
        val q = query.trim()
        when {
            folder != null && q.isNotEmpty() -> dao.searchIn(id, folder!!, q)
            folder != null -> dao.inFolder(id, folder!!)
            q.isNotEmpty() -> dao.search(id, q)
            else -> null
        }
    }?.collectAsState(initial = emptyList()) ?: remember { mutableStateOf(emptyList<Channel>()) }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val fullscreen = ctl.current != null && (landscape || act.inPip.value)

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
            ctl.current != null && fullscreen -> ctl.stop()
            searching -> { searching = false; query = "" }
            folder != null -> folder = null
            ctl.current != null -> ctl.stop()
            else -> back()
        }
    }

    if (fullscreen) {
        PlayerBox(ctl, Modifier.fillMaxSize(), showOverlay = !act.inPip.value)
        return
    }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                if (searching) TextField(
                    query, { query = it }, singleLine = true,
                    placeholder = { Text(if (folder != null) "Buscar en $folder" else "Buscar en toda la lista") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) else Text(folder ?: playlist?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            navigationIcon = {
                IconButton({
                    when { searching -> { searching = false; query = "" }; folder != null -> folder = null; else -> back() }
                }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            },
            actions = {
                if (!searching) IconButton({ searching = true }) { Icon(Icons.Default.Search, "Buscar") }
                IconButton({ refresh() }, enabled = !loading) { Icon(Icons.Default.Refresh, "Actualizar") }
            }
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (ctl.current != null) PlayerBox(ctl, Modifier.fillMaxWidth().aspectRatio(16f / 9f), true)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = Accent, modifier = Modifier.padding(12.dp)) }
            val showChannels = folder != null || query.isNotBlank()
            LazyColumn(Modifier.fillMaxSize()) {
                if (!showChannels) {
                    if (folders.isEmpty() && !loading) item {
                        Text("No hay canales. Pulsa actualizar.", Modifier.padding(16.dp), color = Color.Gray)
                    }
                    items(folders, key = { it.groupName }) { f ->
                        ListItem(
                            headlineContent = { Text(f.groupName) },
                            supportingContent = { Text("${f.count} canales") },
                            leadingContent = { Icon(Icons.Default.Folder, null, tint = Accent) },
                            modifier = Modifier.clickable { folder = f.groupName }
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
                            modifier = Modifier.clickable { ctl.play(ch, channels) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Logo(url: String?) {
    Box(
        Modifier.size(48.dp, 36.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF22252D)),
        contentAlignment = Alignment.Center
    ) {
        if (url != null) AsyncImage(url, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(2.dp))
        else Icon(Icons.Default.Tv, null, tint = Color.Gray)
    }
}

private val resizeModes = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT to "Ajustar",
    AspectRatioFrameLayout.RESIZE_MODE_FILL to "Rellenar",
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Zoom"
)

@OptIn(UnstableApi::class)
@Composable
fun PlayerBox(ctl: PlayerController, modifier: Modifier, showOverlay: Boolean) {
    var mode by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<PlayerView?>(null) }
    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    player = ctl.player
                    keepScreenOn = true
                    setShowNextButton(false); setShowPreviousButton(false)
                    view = this
                }
            },
            update = { it.resizeMode = resizeModes[mode].first },
            modifier = Modifier.fillMaxSize()
        )
        if (showOverlay) {
            // Capa de gestos: deslizar vertical = cambiar canal; toque = mostrar/ocultar controles
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        var acc = 0f
                        detectVerticalDragGestures(
                            onDragStart = { acc = 0f },
                            onDragEnd = {
                                if (acc < -120) ctl.zap(1) else if (acc > 120) ctl.zap(-1)
                            }
                        ) { _, d -> acc += d }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures {
                            view?.let { v -> if (v.isControllerFullyVisible) v.hideController() else v.showController() }
                        }
                    }
            )
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    ctl.current?.name ?: "", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).background(Color(0x88000000), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                TextButton({ mode = (mode + 1) % resizeModes.size }) {
                    Icon(Icons.Default.AspectRatio, null, tint = Color.White)
                    Text(" " + resizeModes[mode].second, color = Color.White)
                }
            }
        }
        ctl.status?.let {
            Text(
                it, color = Color.White,
                modifier = Modifier.align(Alignment.Center).background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(12.dp)
            )
        }
    }
}
