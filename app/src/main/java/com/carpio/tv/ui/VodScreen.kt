package com.carpio.tv.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.carpio.tv.App
import com.carpio.tv.MainActivity
import com.carpio.tv.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Pantalla tras elegir la lista: TV, Pelis o Series. */
@Composable
fun HomeScreen(app: App, id: Long, go: (Screen) -> Unit, back: () -> Unit) {
    BackHandler { back() }
    var name by remember { mutableStateOf("") }
    LaunchedEffect(id) { name = app.db.playlists().get(id)?.name ?: "" }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { first.requestFocus() } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            AppBrand()
            Text("  ·  $name", color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val tiles = listOf(
            Triple("TV en directo", Icons.Default.LiveTv) { go(Screen.Browse(id)) },
            Triple("Películas", Icons.Default.Movie) { go(Screen.Vod(id, "movie")) },
            Triple("Series", Icons.Default.VideoLibrary) { go(Screen.Vod(id, "series")) },
        )
        @Composable
        fun Tile(i: Int, m: Modifier) {
            val (t, ic, on) = tiles[i]
            Card(
                onClick = on,
                modifier = m.let { if (i == 0) it.focusRequester(first) else it }.tvFocus().padding(10.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1F27))
            ) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(ic, null, Modifier.size(56.dp), tint = Accent)
                    Text(t, Modifier.padding(top = 10.dp), color = Color.White, fontSize = 22.sp)
                }
            }
        }
        if (app.isTv) Row(Modifier.fillMaxSize().padding(24.dp)) { repeat(3) { Tile(it, Modifier.weight(1f).fillMaxHeight()) } }
        else Column(Modifier.fillMaxSize().padding(12.dp)) { repeat(3) { Tile(it, Modifier.weight(1f).fillMaxWidth()) } }
    }
}

/** Elemento a reproducir (peli o episodio). */
data class PlayItem(val title: String, val url: String, val poster: String?, val seriesKey: String = "")

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VodScreen(act: MainActivity, app: App, id: Long, kind: String, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val dao = app.db.vod()
    var playlist by remember { mutableStateOf<Playlist?>(null) }
    var xtream by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Vod?>(null) }
    var series by remember { mutableStateOf<Vod?>(null) }
    var playing by remember { mutableStateOf<Pair<List<PlayItem>, Int>?>(null) }
    var resumeAt by remember { mutableLongStateOf(0L) }
    val title = if (kind == "movie") "Películas" else "Series"

    fun refresh() = scope.launch {
        val p = app.db.playlists().get(id) ?: return@launch
        playlist = p
        xtream = app.repo.xtreamOf(p) != null
        if (!xtream) return@launch   // M3U: ya se cargó con la lista
        loading = true; error = null
        runCatching { app.repo.refreshVod(p, kind) }.onFailure { error = "Error al actualizar: ${it.message}" }
        loading = false
    }
    // Se actualiza solo al entrar en la sección (o con el botón)
    LaunchedEffect(Unit) { refresh() }

    val progress by app.db.progress().all().collectAsState(emptyList())
    val prog = remember(progress) { progress.associateBy { it.url } }
    val dbKind = if (kind == "movie") "movie" else if (xtream) "series" else "episode"
    val cats by remember(dbKind) { dao.categories(id, dbKind) }.collectAsState(emptyList())
    val itemsRaw by remember(dbKind, category, query) {
        when {
            query.isNotBlank() -> if (dbKind == "episode") dao.m3uSeriesSearch(id, query) else dao.search(id, dbKind, query)
            category == null -> kotlinx.coroutines.flow.flowOf(emptyList())
            dbKind == "episode" -> dao.m3uSeriesIn(id, category!!)
            else -> dao.inCategory(id, dbKind, category!!)
        }
    }.collectAsState(emptyList())
    // De más moderna a más antigua por el año (del nombre "(2019)" o del dato de la lista); sin año, al final en el orden de la lista
    val items = remember(itemsRaw) { itemsRaw.sortedByDescending { yearOf(it) ?: Int.MIN_VALUE } }
    val cont = remember(progress, kind) {
        progress.filter { !it.watched && it.positionMs > 0 && (if (kind == "movie") it.seriesKey.isEmpty() else it.seriesKey.isNotEmpty()) }
            .sortedByDescending { it.updated }
    }

    playing?.let { (list, start) ->
        VodPlayer(act, app, list, start, resumeAt) { playing = null }
        return
    }
    series?.let { s -> playlist?.let { p -> SeriesScreen(app, p, s, prog, onPlay = { l, i, pos -> resumeAt = pos; playing = l to i }) { series = null }; return } }
    detail?.let { v -> playlist?.let { p -> MovieDetail(app, p, v, prog[v.url], onPlay = { pos -> resumeAt = pos; playing = listOf(PlayItem(v.name, v.url, v.poster)) to 0 }) { detail = null }; return } }

    BackHandler {
        when {
            searching -> { searching = false; query = "" }
            category != null -> category = null
            else -> back()
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {},
            navigationIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ if (category != null) category = null else back() }, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                    AppBrand(showName = !searching)
                }
            },
            actions = {
                IconButton({ searching = !searching; if (!searching) query = "" }, Modifier.tvFocus()) { Icon(Icons.Default.Search, "Buscar") }
                if (xtream) IconButton({ refresh() }, Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Actualizar") }
            }
        )
        Text(listOfNotNull(playlist?.name, title, category).joinToString("  ›  "), Modifier.padding(horizontal = 16.dp),
            fontSize = 12.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(2.dp).background(Accent))
        if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(8.dp),
            placeholder = { Text("Buscar en $title") }, singleLine = true,
            trailingIcon = { IconButton({ searching = false; query = "" }) { Icon(Icons.Default.Close, "Cerrar") } })
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Accent)
        error?.let { Text(it, Modifier.padding(12.dp), color = Accent) }

        if (category == null && query.isBlank()) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (cont.isNotEmpty()) {
                    item { Text("Continuar viendo", Modifier.padding(start = 16.dp, top = 8.dp), color = Color.White, fontWeight = null) }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(cont, key = { it.url }) { pr ->
                                PosterCard(pr.title, pr.poster, pr, Modifier.width(if (app.isTv) 130.dp else 100.dp)) {
                                    resumeAt = pr.positionMs
                                    playing = listOf(PlayItem(pr.title, pr.url, pr.poster, pr.seriesKey)) to 0
                                }
                            }
                        }
                    }
                }
                if (cats.isEmpty() && !loading) item {
                    Text(if (xtream) "No hay $title en esta lista." else "No hay $title en esta lista M3U.", Modifier.padding(16.dp), color = Color.Gray)
                }
                items(cats, key = { it.groupName }) { f ->
                    ListItem(
                        headlineContent = { Text(f.groupName) },
                        supportingContent = { if (dbKind != "episode") Text("${f.count}") },
                        leadingContent = { Icon(Icons.Default.Folder, null, tint = Accent) },
                        modifier = Modifier.tvFocus().clickable { category = f.groupName }
                    )
                }
            }
        } else {
            // Rejilla de carátulas: 5 por fila en la tele
            LazyVerticalGrid(
                columns = if (app.isTv) GridCells.Fixed(5) else GridCells.Adaptive(105.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(if (app.isTv) 24.dp else 8.dp),
                horizontalArrangement = Arrangement.spacedBy(if (app.isTv) 20.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(items, key = { it.id }) { v ->
                    PosterCard(v.name, v.poster, if (v.kind == "movie") prog[v.url] else null, Modifier,
                        sub = listOf(v.year, v.rating.takeIf { it.isNotBlank() }?.let { "★ $it" } ?: "").filter { it.isNotBlank() }.joinToString("  ")) {
                        if (v.kind == "movie") detail = v else series = v
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterCard(title: String, poster: String?, pr: Progress?, modifier: Modifier, sub: String = "", onClick: () -> Unit) {
    Column(modifier.tvFocus().clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Color(0xFF22252D)),
            contentAlignment = Alignment.Center) {
            if (poster != null) AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Default.Movie, null, tint = Color.Gray)
            if (pr?.watched == true) Icon(Icons.Default.CheckCircle, "Visto", Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp), tint = Accent)
            if (pr != null && !pr.watched && pr.durationMs > 0) LinearProgressIndicator(
                progress = { (pr.positionMs.toFloat() / pr.durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp), color = Accent, trackColor = Color(0x66000000))
        }
        Text(title, color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (sub.isNotBlank()) Text(sub, color = Color.Gray, fontSize = 11.sp, maxLines = 1)
    }
}

private val yearRx = Regex("""\((19\d{2}|20\d{2})\)""")
private fun yearOf(v: Vod): Int? = yearRx.findAll(v.name).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    ?: v.year.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }

private fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun MovieDetail(app: App, p: Playlist, v: Vod, pr: Progress?, onPlay: (Long) -> Unit, close: () -> Unit) {
    BackHandler { close() }
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<Repo.VodInfo?>(null) }
    LaunchedEffect(v) { info = app.repo.movieInfo(p, v) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { first.requestFocus() } }
    Row(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp)) {
        Box(Modifier.width(if (app.isTv) 220.dp else 130.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF22252D))) {
            if (v.poster != null) AsyncImage(v.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Column(Modifier.padding(start = 20.dp).weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(close, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            Text(v.name, color = Color.White, fontSize = 24.sp)
            Text(listOf(v.year, v.rating.takeIf { it.isNotBlank() }?.let { "★ $it" } ?: "", info?.duration ?: "", info?.genre ?: "")
                .filter { it.isNotBlank() }.joinToString("  ·  "), color = Color.Gray)
            val resume = pr != null && !pr.watched && pr.positionMs > 0
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ onPlay(if (resume) pr!!.positionMs else 0) }, Modifier.focusRequester(first).tvFocus()) {
                    Icon(Icons.Default.PlayArrow, null); Text(if (resume) " Continuar (${fmtTime(pr!!.positionMs)})" else " Reproducir")
                }
                if (resume) OutlinedButton({ onPlay(0) }, Modifier.tvFocus(), colors = whiteBtn()) { Text("Desde el principio") }
                OutlinedButton({
                    scope.launch {
                        app.db.progress().put(Progress(v.url, 0, pr?.durationMs ?: 0, !(pr?.watched ?: false), System.currentTimeMillis(), v.name, v.poster))
                    }
                }, Modifier.tvFocus(), colors = whiteBtn()) { Text(if (pr?.watched == true) "Marcar no vista" else "Marcar vista") }
            }
            info?.plot?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color(0xFFDDDDDD)) }
            info?.cast?.takeIf { it.isNotBlank() }?.let { Text("Reparto: $it", color = Color.Gray, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun SeriesScreen(app: App, p: Playlist, s: Vod, prog: Map<String, Progress>, onPlay: (List<PlayItem>, Int, Long) -> Unit, close: () -> Unit) {
    BackHandler { close() }
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Repo.SeriesData?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s) { runCatching { app.repo.seriesInfo(p, s) }.onSuccess { data = it }.onFailure { err = "No se pudo cargar: ${it.message}" } }
    val key = "${p.id}:${s.url}"
    val eps = data?.episodes ?: emptyList()
    val seasons = remember(eps) { eps.map { it.season }.distinct() }
    var season by remember(seasons) { mutableIntStateOf(seasons.firstOrNull() ?: 0) }
    // Lista de reproducción: todos los episodios en orden, para pasar al siguiente
    val all = remember(eps) { eps.map { PlayItem("${s.name} · T${it.season}E${it.num} ${it.title}".trim(), it.url, it.image ?: s.poster, key) } }
    val first = remember { FocusRequester() }
    LaunchedEffect(data) { if (data != null) { delay(100); runCatching { first.requestFocus() } } }
    Row(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
        Column(Modifier.width(if (app.isTv) 220.dp else 110.dp)) {
            IconButton(close, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF22252D))) {
                if (s.poster != null) AsyncImage(s.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.padding(start = 16.dp).weight(1f)) {
            Text(s.name, color = Color.White, fontSize = 22.sp, maxLines = 2)
            data?.info?.plot?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color(0xFFDDDDDD), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            if (data == null && err == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = Accent)
            err?.let { Text(it, color = Accent) }
            if (seasons.size > 1) LazyRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(seasons) { n ->
                    FilterChip(season == n, { season = n }, { Text("Temporada $n") }, Modifier.tvFocus(),
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent.copy(alpha = 0.4f)))
                }
            }
            val list = eps.withIndex().filter { it.value.season == season }
            LazyColumn {
                items(list, key = { it.value.url }) { (i, e) ->
                    val pr = prog[e.url]
                    ListItem(
                        headlineContent = { Text("${e.num}. ${e.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            when {
                                pr?.watched == true -> Text("Visto", color = Accent)
                                pr != null && pr.positionMs > 0 -> Text("Visto hasta ${fmtTime(pr.positionMs)}", color = Color.Gray)
                                else -> {}
                            }
                        },
                        leadingContent = { Icon(if (pr?.watched == true) Icons.Default.CheckCircle else Icons.Default.PlayCircle, null,
                            tint = if (pr?.watched == true) Accent else Color.White) },
                        trailingContent = {
                            // Marcar / desmarcar visto
                            IconButton({
                                scope.launch {
                                    app.db.progress().put(Progress(e.url, 0, pr?.durationMs ?: 0, !(pr?.watched ?: false),
                                        System.currentTimeMillis(), all[i].title, all[i].poster, key))
                                }
                            }, Modifier.tvFocus()) { Icon(if (pr?.watched == true) Icons.Default.VisibilityOff else Icons.Default.Visibility, "Marcar visto") }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.let { if (i == list.firstOrNull()?.index) it.focusRequester(first) else it }.tvFocus().clickable {
                            onPlay(all, i, if (pr != null && !pr.watched) pr.positionMs else 0)
                        }
                    )
                }
            }
        }
    }
}

/** Reproductor de pelis/episodios: controles propios, buffer ajustable, guarda la posición y pasa al siguiente episodio. */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayer(act: MainActivity, app: App, list: List<PlayItem>, start: Int, startPos: Long, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var index by remember { mutableIntStateOf(start) }
    var bufSec by remember { mutableIntStateOf(app.prefs.bufferSeconds) }
    fun build(sec: Int): ExoPlayer {
        // Pelis: arranca con hasta 10 s y sigue cargando (también en pausa) hasta el buffer elegido (mín. 30 s)
        val maxMs = maxOf(30, sec) * 1000
        val startMs = minOf(10, sec) * 1000
        return ExoPlayer.Builder(act, DefaultRenderersFactory(act).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true))
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(maxMs, maxMs, startMs, startMs).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(http).setUserAgent(USER_AGENT)))
            .build()
    }
    var player by remember { mutableStateOf(build(bufSec)) }
    var err by remember { mutableStateOf<String?>(null) }
    var paused by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var controls by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    var opts by remember { mutableStateOf(false) }
    var sel by remember { mutableIntStateOf(1) } // 0 −10 s, 1 pausa, 2 +10 s, 3 opciones

    fun progressOf(item: PlayItem, ended: Boolean): Progress {
        val d = player.duration.takeIf { it > 0 } ?: 0
        val p = player.currentPosition
        val watched = ended || (d > 0 && p > d * 0.92)
        return Progress(item.url, if (watched) 0 else p, d, watched, System.currentTimeMillis(), item.title, item.poster, item.seriesKey)
    }
    fun load(i: Int, at: Long) {
        err = null
        player.setMediaItem(MediaItem.fromUri(list[i].url), at)
        player.prepare(); player.playWhenReady = !paused
    }
    val listener = remember {
        object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) scope.launch {
                    app.db.progress().put(progressOf(list[index], true))
                    // Siguiente episodio automático
                    if (index + 1 < list.size) { index++; load(index, app.db.progress().get(list[index].url)?.takeIf { !it.watched }?.positionMs ?: 0) }
                    else close()
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { err = "No se puede reproducir: ${error.errorCodeName}" }
        }
    }
    fun togglePause() { paused = !paused; player.playWhenReady = !paused; touch++ }
    fun seek(d: Long) { player.seekTo((player.currentPosition + d).coerceIn(0, maxOf(0, player.duration))); touch++ }
    fun setBuffer(sec: Int) {
        if (sec == bufSec) return
        bufSec = sec; app.prefs.bufferSeconds = sec
        // Rehace el reproductor con el nuevo buffer y sigue en el mismo punto
        val at = player.currentPosition
        player.removeListener(listener); player.release()
        player = build(sec).also { it.addListener(listener) }
        load(index, at)
    }
    DisposableEffect(Unit) {
        act.playing = true
        player.addListener(listener)
        load(index, startPos)
        if (!app.isTv) act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            val pr = if (player.playbackState != Player.STATE_ENDED) progressOf(list[index], false) else null
            @kotlin.OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
            kotlinx.coroutines.GlobalScope.launch { pr?.let { app.db.progress().put(it) } }
            player.removeListener(listener); player.release()
            act.playing = false
            if (!app.isTv) act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    // Guarda la posición cada 10 s
    LaunchedEffect(index) { while (true) { delay(10_000); if (player.isPlaying) app.db.progress().put(progressOf(list[index], false)) } }
    // Tiempo, duración y cargado
    LaunchedEffect(player) { while (true) { pos = player.currentPosition; dur = player.duration.coerceAtLeast(0); buffered = player.bufferedPosition; delay(500) } }
    // Los controles se ocultan a los 5 s (no en pausa)
    LaunchedEffect(controls, touch, paused) { if (controls && !paused && !opts) { delay(5_000); controls = false } }
    if (opts) VodOptionsDialog(bufSec, { setBuffer(it) }) { opts = false; touch++ }
    BackHandler { if (controls && !paused) controls = false else close() }

    val focus = remember { FocusRequester() }
    LaunchedEffect(opts) { if (!opts) { delay(150); runCatching { focus.requestFocus() } } }
    fun act(i: Int) = when (i) { 0 -> seek(-10_000); 1 -> togglePause(); 2 -> seek(30_000); else -> { opts = true } }
    Box(
        Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val wasHidden = !controls
                controls = true; touch++
                when (e.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (wasHidden) seek(-10_000) else sel = (sel - 1).coerceAtLeast(0); true }
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { if (wasHidden) seek(30_000) else sel = (sel + 1).coerceAtMost(3); true }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> { if (!wasHidden) act(sel); true }
                    android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePause(); true }
                    android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(-10_000); true }
                    android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(30_000); true }
                    android.view.KeyEvent.KEYCODE_MENU -> { opts = true; true }
                    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> true
                    else -> false
                }
            }
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                controls = !controls; touch++
            }
    ) {
        AndroidView(
            factory = { c -> PlayerView(c).apply { useController = false; keepScreenOn = true; setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS) } },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize()
        )
        err?.let { Text(it, Modifier.align(Alignment.Center).background(Color(0xCC1C1F27)).padding(16.dp), color = Color.White) }
        if (paused) Text("⏸  En pausa · cargado ${(buffered - pos).coerceAtLeast(0) / 1000} s", Modifier.align(Alignment.Center)
            .background(Color(0xCC1C1F27), RoundedCornerShape(8.dp)).padding(16.dp), color = Color.White, fontSize = 18.sp)
        if (controls) {
            Text(list[index].title, Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x88000000)).padding(16.dp),
                color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xAA000000)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                // Barra de avance (en el móvil se arrastra); la parte clara es lo ya cargado
                var dragging by remember { mutableStateOf<Float?>(null) }
                Box(Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(progress = { if (dur > 0) (buffered.toFloat() / dur).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth().align(Alignment.Center).height(3.dp), color = Color(0x88FFFFFF), trackColor = Color(0x33FFFFFF))
                    Slider(
                        value = dragging ?: if (dur > 0) pos.toFloat() / dur else 0f,
                        onValueChange = { dragging = it; touch++ },
                        onValueChangeFinished = { dragging?.let { player.seekTo((it * dur).toLong()) }; dragging = null },
                        enabled = !app.isTv && dur > 0,
                        colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color.Transparent,
                            disabledThumbColor = Accent, disabledActiveTrackColor = Accent, disabledInactiveTrackColor = Color.Transparent)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${fmtTime(pos)} / ${fmtTime(dur)}   ·   cargado ${(buffered - pos).coerceAtLeast(0) / 1000} s", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    listOf(Icons.Default.Replay10, if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, Icons.Default.Forward30, Icons.Default.Settings)
                        .forEachIndexed { i, ic ->
                            val on = app.isTv && sel == i
                            FilledIconButton({ sel = i; act(i) }, Modifier.padding(start = 10.dp).size(52.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (on) Accent else Color(0xCC1C1F27), contentColor = Color.White)) {
                                Icon(ic, null, Modifier.size(30.dp))
                            }
                        }
                }
                if (app.isTv) Text("◀ ▶ elegir botón · OK pulsar · ⏪ ⏩ del mando: −10 s / +30 s", color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun VodOptionsDialog(buf: Int, onBuffer: (Int) -> Unit, close: () -> Unit) {
    var v by remember { mutableIntStateOf(buf) }
    fun set(x: Int) { v = x.coerceIn(5, 300) }
    AlertDialog(
        onDismissRequest = close,
        icon = { Icon(Icons.Default.Settings, null) },
        title = { Text("Buffer") },
        text = {
            val view = androidx.compose.ui.platform.LocalView.current
            LaunchedEffect(Unit) { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$v segundos", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text("Cuánto vídeo se descarga por adelantado. En pausa se sigue cargando.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ set(v - 10) }, Modifier.tvFocus(), colors = whiteBtn()) { Text("−10") }
                    OutlinedButton({ set(v + 10) }, Modifier.tvFocus(), colors = whiteBtn()) { Text("+10") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(30, 60, 120, 300).forEach { x ->
                        TextButton({ set(x) }, Modifier.tvFocus().background(if (v == x) Accent.copy(alpha = 0.25f) else Color.Transparent, RoundedCornerShape(8.dp)),
                            colors = whiteBtn()) { Text(if (x >= 60) "${x / 60} min" else "${x}s") }
                    }
                }
            }
        },
        confirmButton = { Button({ onBuffer(v); close() }, Modifier.tvFocus()) { Text("OK") } },
        dismissButton = { TextButton(close, Modifier.tvFocus(), colors = whiteBtn()) { Text("Cancelar") } },
        containerColor = Color(0xB31C1F27), iconContentColor = Accent, titleContentColor = Color.White, textContentColor = Color(0xFFDDDDDD)
    )
}
