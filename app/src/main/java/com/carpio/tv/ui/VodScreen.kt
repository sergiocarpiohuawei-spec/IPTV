package com.carpio.tv.ui

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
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
            Text("  ·  $name", Modifier.weight(1f), color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!app.isTv) IconButton({ go(Screen.Downloads(id)) }) { Icon(Icons.Default.DownloadForOffline, "Descargas") }
        }
        val tiles = listOf(
            Triple("TV en directo", Icons.Default.LiveTv) { go(Screen.Browse(id)) },
            Triple("Películas", Icons.Default.Movie) { go(Screen.Vod(id, "movie")) },
            Triple("Series", Icons.Default.VideoLibrary) { go(Screen.Vod(id, "series")) },
        )
        // Estilo "banner": degradado por sección, icono gigante de fondo y texto grande abajo a la izquierda
        val grads = listOf(Color(0xFFB71C1C), Color(0xFF37474F), Color(0xFF4A148C))
        @Composable
        fun Tile(i: Int, m: Modifier) {
            val (t, ic, on) = tiles[i]
            var focused by remember { mutableStateOf(false) }
            Box(
                m.padding(10.dp)
                    .let { if (i == 0) it.focusRequester(first) else it }
                    .onFocusChanged { focused = it.isFocused }
                    .clip(RoundedCornerShape(20.dp))
                    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(grads[i], Color(0xFF1C1F27))))
                    .border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(20.dp))
                    .clickable(onClick = on)
            ) {
                Icon(ic, null, Modifier.align(Alignment.TopEnd).offset(x = 24.dp, y = (-12).dp).size(if (app.isTv) 200.dp else 150.dp),
                    tint = Color.White.copy(alpha = 0.18f))
                Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                    Text(t, color = Color.White, fontSize = if (app.isTv) 30.sp else 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // Tele o móvil en horizontal: los tres en fila (en columna no cabe el texto)
        val cfg = androidx.compose.ui.platform.LocalConfiguration.current
        if (app.isTv || cfg.screenWidthDp > cfg.screenHeightDp) Row(Modifier.fillMaxSize().padding(if (app.isTv) 24.dp else 8.dp)) { repeat(3) { Tile(it, Modifier.weight(1f).fillMaxHeight()) } }
        else Column(Modifier.fillMaxSize().padding(12.dp)) { repeat(3) { Tile(it, Modifier.weight(1f).fillMaxWidth()) } }
    }
}

/** Elemento a reproducir (peli o episodio). */
data class PlayItem(val title: String, val url: String, val poster: String?, val seriesKey: String = "", val src: String = url, val cover: String? = poster)

/** Pseudo-carpeta de lo añadido en los últimos 30 días. */
private const val RECENT = "\u0000recent"
private const val RECENT_NAME = "Añadidas recientemente"
private const val SEP = "\u0001"
/** Pseudo-carpeta de favoritas. */
private const val FAV = "\u0000fav"

private fun Fav.toVod() = Vod(id = -(url.hashCode().toLong() and 0x7fffffffL) - 1, playlistId = playlistId, kind = kind, category = category,
    name = name, poster = poster, url = url, year = year, series = series, idx = 0)   // RECENT + SEP + carpeta = novedades de esa carpeta

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VodScreen(act: MainActivity, app: App, id: Long, kind: String, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val dao = app.db.vod()
    var playlist by remember { mutableStateOf<Playlist?>(null) }
    var xtream by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Vod?>(null) }
    var series by remember { mutableStateOf<Vod?>(null) }
    var playing by remember { mutableStateOf<Pair<List<PlayItem>, Int>?>(null) }
    var resumeAt by remember { mutableLongStateOf(0L) }
    val title = if (kind == "movie") "Películas" else "Series"
    // Se guardan aquí para volver al mismo sitio al salir de una peli o serie
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val catState = androidx.compose.foundation.lazy.rememberLazyListState()
    val epState = androidx.compose.foundation.lazy.rememberLazyListState()
    var lastId by remember { mutableLongStateOf(-1L) }
    var lastEp by remember { mutableStateOf<String?>(null) }
    val itemFocus = remember { FocusRequester() }
    val seriesCache = remember { mutableStateMapOf<String, Repo.SeriesData>() }
    val seasonSel = remember { mutableStateMapOf<String, Int>() }

    fun refresh(force: Boolean) = scope.launch {
        val p = app.db.playlists().get(id) ?: return@launch
        playlist = p
        xtream = app.repo.xtreamOf(p) != null
        if (!xtream) return@launch   // M3U: ya se cargó con la lista
        loading = true; error = null
        runCatching { app.repo.refreshVod(p, kind, force) { n -> attempt = n } }
            .onFailure { error = "No se pudo actualizar tras 10 intentos (${it.message}). Se muestra lo último guardado." }
        loaded = true
        loading = false
    }
    // Se actualiza solo al entrar en la sección (o con el botón)
    LaunchedEffect(Unit) { refresh(false) }

    val progress by app.db.progress().all().collectAsState(emptyList())
    val prog = remember(progress) { progress.associateBy { it.url } }
    val dbKind = if (kind == "movie") "movie" else if (xtream) "series" else "episode"
    val cats by remember(dbKind) { dao.categories(id, dbKind) }.collectAsState(emptyList())
    val since = remember { System.currentTimeMillis() / 1000 - 30L * 86400 }
    val recentN by remember(dbKind) { if (dbKind == "episode") dao.m3uSeriesRecentCount(id, since) else dao.recentCount(id, dbKind, since) }.collectAsState(0)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val recentCats by remember(dbKind) { if (dbKind == "episode") dao.m3uSeriesRecentCats(id, since) else dao.recentCats(id, dbKind, since) }.collectAsState(emptyList())
    var focusedPoster by remember { mutableStateOf<Long?>(null) }
    val favKind = if (kind == "movie") "movie" else "series"
    val favs by remember(favKind) { app.db.favs().all(id, favKind) }.collectAsState(emptyList())
    val favUrls = remember(favs) { favs.map { it.url }.toSet() }
    var favAsk by remember { mutableStateOf<Vod?>(null) }
    fun toggleFav(v: Vod) = scope.launch {
        if (v.url in favUrls) app.db.favs().remove(id, v.url)
        else app.db.favs().put(Fav(id, favKind, v.name, v.poster, v.url, v.series, v.year, v.category, System.currentTimeMillis()))
    }
    val searchFocus = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val dls by app.db.downloads().all().collectAsState(emptyList())
    val dlMap = remember(dls) { dls.associateBy { it.url } }
    val searchCat = category?.let { c -> when { c == FAV || c == RECENT -> null; c.startsWith(RECENT + SEP) -> c.substringAfter(SEP); else -> c } }
    val firstItemFocus = remember { FocusRequester() }
    fun toResults() { if (runCatching { firstItemFocus.requestFocus() }.isFailure) focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }
    // Busca al dejar de escribir un momento, no con cada letra
    val typed by produceState("", query) { if (query.isNotBlank()) delay(250); value = query }
    val items by remember(dbKind, category, typed) {
        val q = globOf(typed)
        when {
            // Dentro de una carpeta (p. ej. un idioma) se busca solo en ella
            typed.isNotBlank() && category == FAV -> app.db.favs().all(id, favKind).map { l -> l.filter { matches(it.name, typed) }.map { it.toVod() } }
            typed.isNotBlank() && searchCat != null -> if (dbKind == "episode") dao.m3uSeriesSearchIn(id, searchCat, q) else dao.searchIn(id, dbKind, searchCat, q)
            typed.isNotBlank() -> if (dbKind == "episode") dao.m3uSeriesSearch(id, q) else dao.search(id, dbKind, q)
            category == null -> kotlinx.coroutines.flow.flowOf(emptyList())
            category == FAV -> app.db.favs().all(id, favKind).map { l -> l.map { it.toVod() } }
            category!!.startsWith(RECENT + SEP) -> category!!.substringAfter(SEP).let { c ->
                if (dbKind == "episode") dao.m3uSeriesRecentIn(id, c, since) else dao.recentIn(id, dbKind, c, since) }
            dbKind == "episode" -> dao.m3uSeriesIn(id, category!!)
            else -> dao.inCategory(id, dbKind, category!!)
        }.let { f ->
            // De más moderna a más antigua por el año (del nombre "(2019)" o del dato de la lista); sin año, al final en el orden de la lista.
            // Fuera del hilo de la pantalla: con miles de carátulas la tele se quedaba parada al abrir la carpeta
            if ((category?.startsWith(RECENT) == true || category == FAV) && typed.isBlank()) f
            else f.map { l -> l.map { it to (yearOf(it) ?: Int.MIN_VALUE) }.sortedByDescending { it.second }.map { it.first } }
        }.flowOn(kotlinx.coroutines.Dispatchers.Default)
    }.collectAsState(emptyList())
    val cont = remember(progress, kind) {
        progress.filter { !it.watched && it.positionMs > 0 && (if (kind == "movie") it.seriesKey.isEmpty() else it.seriesKey.isNotEmpty()) }
            .sortedByDescending { it.updated }
            // De cada serie, solo el capítulo por el que se va
            .distinctBy { it.seriesKey.ifEmpty { it.url } }
    }

    // Continuar un episodio: se busca su serie para que pase al siguiente capítulo como al abrirlo desde la ficha
    var opening by remember { mutableStateOf(false) }
    fun resume(pr: Progress) = scope.launch {
        if (opening) return@launch
        var list = listOf(PlayItem(pr.title, pr.url, pr.poster, pr.seriesKey)); var at = 0
        if (pr.seriesKey.isNotEmpty()) {
            opening = true
            try {
                kotlinx.coroutines.withTimeoutOrNull(8_000) {
                    val sUrl = pr.seriesKey.substringAfter(':')
                    // La enviada desde el móvil lleva el número de lista del móvil: se prueba también con la lista abierta
                    listOfNotNull(pr.seriesKey.substringBefore(':').toLongOrNull(), id).distinct().firstNotNullOfOrNull { pid ->
                        try {
                            val p = app.db.playlists().get(pid)!!
                            val s = if (app.repo.xtreamOf(p) != null) dao.byUrl(pid, "series", sUrl)!!
                                else Vod(playlistId = pid, kind = "series", category = "", name = sUrl, poster = pr.poster, url = sUrl, series = sUrl, idx = 0)
                            val data = seriesCache[sUrl]?.takeIf { pid == id } ?: app.repo.seriesInfo(p, s).also { if (pid == id) seriesCache[sUrl] = it }
                            // Se conserva la clave con la que se guardó, para que siga siendo la misma serie
                            episodeItems(pid, s, data.episodes).map { it.copy(seriesKey = pr.seriesKey) }.takeIf { l -> l.any { it.url == pr.url } }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                    }
                }?.let { all -> val i = all.indexOfFirst { it.url == pr.url }; if (i >= 0) { list = all; at = i } }
            } finally { opening = false }
        }
        resumeAt = pr.positionMs
        playing = list to at
    }

    LaunchedEffect(category, query) { gridState.scrollToItem(0) }
    // Al volver de la peli/serie: foco en la que se eligió
    val atList = playing == null && detail == null && series == null
    LaunchedEffect(atList) { if (atList && lastId >= 0) { delay(150); runCatching { itemFocus.requestFocus() } } }
    playing?.let { (list0, start) ->
        // Si está descargado, se reproduce el archivo del móvil
        val list = remember(list0) { list0.map { it.copy(src = Downloads.localFile(ctx, dlMap[it.url]) ?: it.src) } }
        VodPlayer(act, app, list, start, resumeAt) {
            // Pelis: al salir se vuelve al listado (no a la ficha); series: a sus episodios
            if (list.firstOrNull()?.seriesKey.isNullOrEmpty()) detail = null
            playing = null
        }
        return
    }
    series?.let { s -> playlist?.let { p -> SeriesScreen(app, p, s, prog, dlMap, s.url in favUrls, { toggleFav(s) }, seriesCache, seasonSel, epState, lastEp, onPlay = { l, i, pos -> lastEp = l[i].url; resumeAt = pos; playing = l to i }) { series = null }; return } }
    detail?.let { v -> playlist?.let { p -> MovieDetail(app, p, v, prog[v.url], dlMap[v.url], v.url in favUrls, { toggleFav(v) }, onPlay = { pos -> resumeAt = pos; playing = listOf(PlayItem(v.name, v.url, v.poster)) to 0 }) { detail = null }; return } }

    BackHandler {
        when {
            // Tele: si has bajado por el catálogo, Atrás sube arriba del todo y deja el foco en la lupa
            app.isTv && !searching && (category != null) && (gridState.firstVisibleItemIndex > 0) -> scope.launch {
                gridState.scrollToItem(0); delay(100); runCatching { searchFocus.requestFocus() }
            }
            searching -> { searching = false; query = "" }
            category?.startsWith(RECENT + SEP) == true -> category = RECENT
            category != null -> category = null
            else -> back()
        }
    }
    favAsk?.let { v ->
        val isFav = v.url in favUrls
        val okF = remember { FocusRequester() }
        // Mando: el OK que abrió el diálogo sigue pulsado; se ignora hasta soltarlo
        var armed by remember(v) { mutableStateOf(false) }
        LaunchedEffect(v) { delay(150); runCatching { okF.requestFocus() }; delay(1200); armed = true }
        val guard = Modifier.onPreviewKeyEvent { e ->
            val k = e.nativeKeyEvent.keyCode
            if (k != android.view.KeyEvent.KEYCODE_DPAD_CENTER && k != android.view.KeyEvent.KEYCODE_ENTER) false
            else if (armed) false
            else { if (e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_UP) armed = true; true }
        }
        AlertDialog(onDismissRequest = { favAsk = null },
            title = { Text(v.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text(if (isFav) "¿Quitar de favoritas?" else "¿Añadir a favoritas? Aparecerá en la estrella ★ de arriba.") },
            confirmButton = { TextButton({ toggleFav(v); favAsk = null }, guard.focusRequester(okF).tvFocus()) { Text(if (isFav) "Quitar" else "★ Añadir") } },
            dismissButton = { TextButton({ favAsk = null }, guard.tvFocus()) { Text("Cancelar") } })
    }
    // Cabecera flotante y translúcida: el contenido pasa por debajo; al bajar se oscurece
    var headerH by remember { mutableIntStateOf(0) }
    val topPad = with(androidx.compose.ui.platform.LocalDensity.current) { headerH.toDp() }
    val scrolled = if (category == null && query.isBlank()) catState.firstVisibleItemIndex > 0 || catState.firstVisibleItemScrollOffset > 24
        else gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 24
    val barA by androidx.compose.animation.core.animateFloatAsState(if (scrolled) 0.94f else 0.6f, label = "bar")
    // En la tele, el contenido va debajo de la cabecera (si no, el foco podría quedar tapado al subir)
    val padTop = if (app.isTv) 0.dp else topPad
    Box(Modifier.fillMaxSize()) {
      Box(Modifier.fillMaxSize().padding(top = if (app.isTv) topPad else 0.dp)) {

        if (category == RECENT && query.isBlank()) {
            // Novedades con el mismo árbol de carpetas de la lista (idiomas, géneros…)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = padTop)) {
                items(recentCats, key = { it.groupName }) { f ->
                    ListItem(
                        headlineContent = { Text(f.groupName) },
                        supportingContent = { Text("${f.count} nuevas") },
                        leadingContent = { Icon(Icons.Default.Folder, null, tint = Accent) },
                        modifier = Modifier.tvFocus().clickable { category = RECENT + SEP + f.groupName }
                    )
                }
            }
        } else if (category == null && query.isBlank()) {
            LazyColumn(Modifier.fillMaxSize(), state = catState, contentPadding = PaddingValues(top = padTop)) {
                if (cont.isNotEmpty()) {
                    item { Text("Continuar viendo", Modifier.padding(start = 16.dp, top = 8.dp), color = Color.White, fontWeight = null) }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(cont, key = { it.url }) { pr ->
                                ContinueCard(pr, app.isTv, onRemove = { scope.launch { if (pr.seriesKey.isEmpty()) app.db.progress().remove(pr.url) else app.db.progress().removeSeries(pr.seriesKey) } }) { resume(pr) }
                            }
                        }
                    }
                }
                if (cats.isEmpty() && !loading && (loaded || !xtream)) item {
                    Text(if (xtream) "No hay $title en esta lista." else "No hay $title en esta lista M3U.", Modifier.padding(16.dp), color = Color.Gray)
                }
                if (recentN > 0) item(key = RECENT) {
                    ListItem(
                        headlineContent = { Text(RECENT_NAME, color = Color.White) },
                        supportingContent = { Text("$recentN en los últimos 30 días") },
                        leadingContent = { Icon(Icons.Default.NewReleases, null, tint = Accent) },
                        modifier = Modifier.tvFocus().clickable { category = RECENT }
                    )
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
            // Rejilla de carátulas: 10 por fila en la tele
            LazyVerticalGrid(
                state = gridState,
                // Móvil: siempre 3 en vertical (aunque tenga la pantalla ampliada); tablet: 5; en horizontal, según el ancho
                columns = if (app.isTv) GridCells.Fixed(10) else androidx.compose.ui.platform.LocalConfiguration.current.let { c ->
                    GridCells.Fixed(if (c.screenWidthDp > c.screenHeightDp) maxOf(5, c.screenWidthDp / 125) else if (app.isTablet) 5 else 3) },
                modifier = Modifier.fillMaxSize(),
                contentPadding = (if (app.isTv) 24.dp else 8.dp).let { e -> PaddingValues(start = e, end = e, bottom = e, top = padTop + e) },
                horizontalArrangement = Arrangement.spacedBy(if (app.isTv) 16.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (category == FAV && items.isEmpty() && query.isBlank()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    Text(if (app.isTv) "Aún no hay favoritas. Mantén pulsado OK sobre una carátula para añadirla." else "Aún no hay favoritas. Mantén pulsada una carátula para añadirla.",
                        Modifier.padding(16.dp), color = Color.Gray)
                }
                items(items, key = { it.id }) { v ->
                    PosterCard(v.name, v.poster, if (v.kind == "movie") prog[v.url] else null,
                        (if (v.id == lastId) Modifier.focusRequester(itemFocus) else Modifier).let { m -> if (v.id == items.firstOrNull()?.id) m.focusRequester(firstItemFocus) else m }, small = app.isTv,
                        isNew = v.added >= since, quality = qualityOf(v.name), tv = app.isTv,
                        dim = focusedPoster != null && focusedPoster != v.id, onFocus = { f -> if (f) focusedPoster = v.id else if (focusedPoster == v.id) focusedPoster = null },
                        fav = v.url in favUrls, onLong = { favAsk = v }) {
                        if (v.kind != "movie" && v.id != lastId) { lastEp = null; scope.launch { epState.scrollToItem(0) } }
                        lastId = v.id
                        if (v.kind == "movie") detail = v else series = v
                    }
                }
            }
        }
      }
        Column(Modifier.fillMaxWidth().onSizeChanged { headerH = it.height }
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF0B0C10).copy(alpha = barA), Color(0xFF0B0C10).copy(alpha = barA * 0.8f))))) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            title = {},
            navigationIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ if (category?.startsWith(RECENT + SEP) == true) category = RECENT else if (category != null) category = null else back() }, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                    AppBrand(showName = !searching, onClick = back)
                }
            },
            actions = {
                IconButton({ searching = !searching; if (!searching) query = "" }, Modifier.focusRequester(searchFocus).tvFocus()) { Icon(Icons.Default.Search, "Buscar") }
                // Favoritas: carpeta propia, como los canales fijos
                IconButton({ searching = false; query = ""; category = if (category == FAV) null else FAV }, Modifier.tvFocus()) {
                    BadgedBox(badge = { if (favs.isNotEmpty()) Badge { Text("${favs.size}") } }) {
                        Icon(if (category == FAV) Icons.Default.Star else Icons.Default.StarBorder, "Favoritas", tint = if (category == FAV) Color(0xFFFFC107) else LocalContentColor.current)
                    }
                }
                if (xtream) IconButton({ refresh(true) }, Modifier.tvFocus()) { Icon(Icons.Default.Refresh, "Actualizar") }
            }
        )
        Text(listOfNotNull(playlist?.name, title, category?.let { if (it.startsWith(RECENT)) RECENT_NAME else if (it == FAV) "★ Favoritas" else null }, category?.takeIf { it != RECENT && it != FAV }?.substringAfter(SEP)).joinToString("  ›  "), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            fontSize = 12.sp, color = Color(0xFFAAAAAA), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (searching) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(8.dp).onPreviewKeyEvent { e ->
                // Con el mando: ▼ baja a los resultados
                if (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && e.type == KeyEventType.KeyDown) { toResults(); true } else false
            },
            placeholder = { Text(if (category == FAV) "Buscar en favoritas" else searchCat?.let { "Buscar en $it" } ?: "Buscar en todas las $title") }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = {
                scope.launch { delay(200); toResults() }
            }),
            trailingIcon = { IconButton({ searching = false; query = "" }) { Icon(Icons.Default.Close, "Cerrar") } })
        if (opening) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Accent)
            Text("Abriendo el episodio…", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Color.Gray, fontSize = 12.sp)
        } else if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Accent)
            Text(if (attempt <= 1) "Cargando $title…" else "Cargando $title… (intento $attempt de 10)",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Color.Gray, fontSize = 12.sp)
        }
        error?.let { Text(it, Modifier.padding(12.dp), color = Accent) }
        }
    }
}

@Composable
private fun ContinueCard(pr: Progress, tv: Boolean, onRemove: () -> Unit, onClick: () -> Unit) {
    // Carátula a la izquierda, título a la derecha y aspa para quitarla de "Continuar viendo"
    Row(Modifier.width(if (tv) 270.dp else 250.dp)) {
        Row(Modifier.weight(1f).tvFocus().tvLongPress(onRemove).clip(RoundedCornerShape(6.dp)).background(Color(0xFF1C1F27)).clickable(onClick = onClick).padding(4.dp)) {
            Box(Modifier.width(if (tv) 60.dp else 64.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp)).background(Color(0xFF22252D))) {
                if (pr.poster != null) AsyncImage(pr.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (pr.durationMs > 0) LinearProgressIndicator(progress = { (pr.positionMs.toFloat() / pr.durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp), color = Accent, trackColor = Color(0x66000000))
            }
            Column(Modifier.padding(start = 8.dp, end = 4.dp)) {
                Text(pr.title, color = Color.White, fontSize = if (tv) 11.sp else 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (pr.positionMs <= NEXT_UP) Text("Siguiente capítulo", color = Accent, fontSize = 11.sp)
                else Text(fmtTime(pr.positionMs) + if (pr.durationMs > 0) " / " + fmtTime(pr.durationMs) else "", color = Color.Gray, fontSize = 11.sp)
            }
        }
        // Aspa al lado (no encima) para que con el mando se llegue con ▶
        IconButton(onRemove, Modifier.size(34.dp).tvFocus()) {
            Icon(Icons.Default.Close, "Quitar de continuar viendo", Modifier.size(18.dp), tint = Color.White)
        }
    }
}

@Composable
@kotlin.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun PosterCard(title: String, poster: String?, pr: Progress?, modifier: Modifier, sub: String = "", small: Boolean = false,
                       isNew: Boolean = false, quality: String? = null, tv: Boolean = false, dim: Boolean = false,
                       onFocus: (Boolean) -> Unit = {}, fav: Boolean = false, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    // Tele: la elegida crece un 10 %, con sombra y borde blanco; las demás se oscurecen un poco
    var focused by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (tv && focused) 1.1f else 1f, label = "z")
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (tv && dim) 0.55f else 1f, label = "a")
    Column(modifier.zIndex(if (focused) 1f else 0f)
        .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
        .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
        .let { if (onLong != null) it.tvLongPress(onLong) else it }
        .clip(RoundedCornerShape(6.dp))
        .combinedClickable(onLongClick = onLong, onClick = onClick).padding(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)
            .shadow(if (tv && focused) 16.dp else 0.dp, RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp)).background(Color(0xFF22252D))
            .border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center) {
            if (poster != null) AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Default.Movie, null, tint = Color.Gray)
            // Etiquetas: NUEVO / ✓ VISTA a la izquierda, calidad a la derecha
            val ls = if (small) 8.sp else 10.sp
            Column(Modifier.align(Alignment.TopStart).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (isNew) Badge("NUEVO", Accent, Color.White, ls)
                if (pr?.watched == true) Badge("✓ VISTA", Color(0xFF2E7D32), Color.White, ls)
            }
            quality?.let { Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { Badge(it, Color.White, Color.Black, ls) } }
            if (fav) Icon(Icons.Default.Star, "Favorita", Modifier.align(Alignment.BottomEnd).padding(4.dp).size(if (small) 16.dp else 20.dp), tint = Color(0xFFFFC107))
            if (pr != null && !pr.watched && pr.durationMs > 0) LinearProgressIndicator(
                progress = { (pr.positionMs.toFloat() / pr.durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp), color = Accent, trackColor = Color(0x66000000))
        }
        Text(title, color = Color.White, fontSize = if (small) 9.sp else 12.sp, lineHeight = if (small) 11.sp else 15.sp,
            maxLines = if (small) 3 else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (sub.isNotBlank()) Text(sub, color = Color.Gray, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun Badge(t: String, bg: Color, fg: Color, size: androidx.compose.ui.unit.TextUnit) =
    Text(t, Modifier.clip(RoundedCornerShape(3.dp)).background(bg).padding(horizontal = 4.dp, vertical = 1.dp),
        color = fg, fontSize = size, lineHeight = size, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)

/** "4K" o "HD" si el nombre (o su carpeta) lo indica. */
private val q4k = Regex("""(?i)(\b4k\b|\buhd\b|2160p?)""")
private val qhd = Regex("""(?i)(\bfhd\b|1080p?|\bhd\b|720p)""")
private fun qualityOf(n: String): String? = when { q4k.containsMatchIn(n) -> "4K"; qhd.containsMatchIn(n) -> "HD"; else -> null }

private val yearRx = Regex("""\((19\d{2}|20\d{2})\)""")
private fun yearOf(v: Vod): Int? = yearRx.findAll(v.name).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    ?: v.year.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }

private fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
@kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun MovieDetail(app: App, p: Playlist, v: Vod, pr: Progress?, dl: Download?, fav: Boolean, onFav: () -> Unit, onPlay: (Long) -> Unit, close: () -> Unit) {
    BackHandler { close() }
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<Repo.VodInfo?>(null) }
    LaunchedEffect(v) { info = app.repo.movieInfo(p, v) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { first.requestFocus() } }
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = app.isTv || cfg.screenWidthDp > cfg.screenHeightDp
    val resume = pr != null && !pr.watched && pr.positionMs > 0
    var askDl by remember { mutableStateOf(false) }
    var casting by remember { mutableStateOf(false) }
    val ctx0 = androidx.compose.ui.platform.LocalContext.current
    if (casting) CastDialog(v.name, v.url, org.json.JSONObject().put("vod", true).put("poster", v.poster ?: "")
        .put("pos", if (resume) pr!!.positionMs else 0L), onDismiss = { casting = false }) {
        casting = false
        android.widget.Toast.makeText(ctx0, "Reproduciendo en la TV", android.widget.Toast.LENGTH_SHORT).show()
    }
    @Composable
    fun Poster(w: androidx.compose.ui.unit.Dp) = Box(Modifier.width(w).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF22252D))) {
        if (v.poster != null) AsyncImage(v.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
    @Composable
    fun Meta() = Text(listOf(v.year, info?.duration ?: "", info?.genre ?: "").filter { it.isNotBlank() }.joinToString("  ·  "), color = Color.Gray, fontSize = 13.sp)
    // Botones: en fila si caben; en móvil vertical, uno debajo de otro a todo el ancho
    @Composable
    fun Buttons(full: Boolean) {
        val bm = if (full) Modifier.fillMaxWidth() else Modifier
        Button({ onPlay(if (resume) pr!!.positionMs else 0) }, bm.focusRequester(first).tvFocus()) {
            Icon(Icons.Default.PlayArrow, null); Text(if (resume) " Continuar (${fmtTime(pr!!.positionMs)})" else " Reproducir", maxLines = 1)
        }
        if (resume) OutlinedButton({ onPlay(0) }, bm.tvFocus(), colors = whiteBtn()) { Text("Desde el principio", maxLines = 1) }
        OutlinedButton({
            scope.launch { app.db.progress().put(Progress(v.url, 0, pr?.durationMs ?: 0, !(pr?.watched ?: false), System.currentTimeMillis(), v.name, v.poster)) }
        }, bm.tvFocus(), colors = whiteBtn()) { Text(if (pr?.watched == true) "Marcar no vista" else "Marcar vista", maxLines = 1) }
        OutlinedButton(onFav, bm.tvFocus(), colors = whiteBtn()) {
            Icon(if (fav) Icons.Default.Star else Icons.Default.StarBorder, null, tint = if (fav) Color(0xFFFFC107) else Color.White)
            Text(if (fav) " Favorita" else " Añadir a favoritas", maxLines = 1)
        }
        // Solo móvil: enviarla a CarpioTV en la tele (sigue donde la dejaste)
        if (!app.isTv) OutlinedButton({ casting = true }, bm, colors = whiteBtn()) {
            Icon(Icons.Default.Cast, null); Text(" Ver en la TV", maxLines = 1)
        }
        // Solo móvil: descargar para verla sin conexión
        if (!app.isTv) OutlinedButton({ if (dl == null) askDl = true }, bm, colors = whiteBtn()) {
            Icon(if (dl == null) Icons.Default.Download else Icons.Default.DownloadDone, null)
            Text(if (dl == null) " Descargar" else " En descargas", maxLines = 1)
        }
    }
    if (askDl) DownloadDialog(app, PlayItem(v.name, v.url, v.poster)) { askDl = false }
    Box(Modifier.fillMaxSize()) {
    Backdrop(v.poster)
    if (wide) Row(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp)) {
        Poster(if (app.isTv) 220.dp else 150.dp)
        Column(Modifier.padding(start = 20.dp).weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(close, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            Text(v.name, color = Color.White, fontSize = 24.sp)
            Meta()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Buttons(false) }
            info?.plot?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color(0xFFDDDDDD)) }
            info?.cast?.takeIf { it.isNotBlank() }?.let { Text("Reparto: $it", color = Color.Gray, fontSize = 13.sp) }
        }
    } else Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        IconButton(close, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
        Row {
            Poster(110.dp)
            Column(Modifier.padding(start = 14.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(v.name, color = Color.White, fontSize = 20.sp, lineHeight = 24.sp)
                Meta()
            }
        }
        Buttons(true)
        info?.plot?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color(0xFFDDDDDD)) }
        info?.cast?.takeIf { it.isNotBlank() }?.let { Text("Reparto: $it", color = Color.Gray, fontSize = 13.sp) }
        Spacer(Modifier.height(16.dp))
    }
    }
}

/** "Alice in Borderland S01E03 - El juego" -> "El juego"; si no queda nada, "Episodio 3". */
private fun episodeTitle(series: String, e: Repo.Episode): String {
    var t = e.title.trim()
    if (series.isNotBlank() && t.startsWith(series, ignoreCase = true)) t = t.substring(series.length)
    t = t.replace(Regex("""(?i)\b[S]\d{1,2}\s*[E]\d{1,3}\b"""), "").trim().trim('-', ':', '·', '|', '.', ',').trim()
    return t.ifBlank { "Episodio ${e.num}" }
}

/** Episodios de la serie, en orden, listos para reproducir. */
private fun episodeItems(pid: Long, s: Vod, eps: List<Repo.Episode>) = eps.map {
    PlayItem("${s.name} · T${it.season}E${it.num} ${episodeTitle(s.name, it)}", it.url, it.image ?: s.poster, "$pid:${s.url}", cover = s.poster ?: it.image)
}

@Composable
private fun SeriesScreen(app: App, p: Playlist, s: Vod, prog: Map<String, Progress>, dls: Map<String, Download>, fav: Boolean, onFav: () -> Unit, cache: MutableMap<String, Repo.SeriesData>,
                         seasonSel: MutableMap<String, Int>, epState: androidx.compose.foundation.lazy.LazyListState, lastEp: String?,
                         onPlay: (List<PlayItem>, Int, Long) -> Unit, close: () -> Unit) {
    BackHandler { close() }
    val scope = rememberCoroutineScope()
    // Lo ya cargado se reutiliza al volver de un episodio
    var data by remember { mutableStateOf(cache[s.url]) }
    var err by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var tryN by remember { mutableIntStateOf(1) }
    LaunchedEffect(s, attempt) {
        if (data != null && attempt == 0) return@LaunchedEffect
        err = null
        runCatching { app.repo.seriesInfo(p, s) { n -> tryN = n } }.onSuccess { data = it; cache[s.url] = it; if (it.episodes.isEmpty()) err = "Esta serie no tiene episodios en el servidor." }
            .onFailure { err = "El servidor no ha respondido tras 6 intentos (${it.message}). Prueba más tarde o pulsa Reintentar." }
    }
    val key = "${p.id}:${s.url}"
    val eps = data?.episodes ?: emptyList()
    val seasons = remember(eps) { eps.groupBy { it.season }.map { it.key to it.value.size } }
    var season by remember(seasons) { mutableIntStateOf(seasonSel[s.url]?.takeIf { n -> seasons.any { it.first == n } } ?: seasons.firstOrNull()?.first ?: 0) }
    LaunchedEffect(season) { seasonSel[s.url] = season }
    val all = remember(eps) { episodeItems(p.id, s, eps) }
    val first = remember { FocusRequester() }
    LaunchedEffect(data) { if (data != null) { delay(100); runCatching { first.requestFocus() } } }
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = app.isTv || cfg.screenWidthDp > cfg.screenHeightDp
    val list = eps.withIndex().filter { it.value.season == season }
    var askDl by remember { mutableStateOf<PlayItem?>(null) }
    // Enviar un capítulo a la tele: van también los siguientes, para que pase solo al próximo
    var castIdx by remember { mutableStateOf<Int?>(null) }
    val ctxS = androidx.compose.ui.platform.LocalContext.current
    castIdx?.let { ci ->
        val it0 = all[ci]
        val pr0 = prog[it0.url]
        val items = org.json.JSONArray().also { a -> all.forEach { p -> a.put(org.json.JSONObject().put("name", p.title).put("url", p.url).put("poster", p.poster ?: "").put("cover", p.cover ?: "")) } }
        CastDialog(it0.title, it0.url, org.json.JSONObject().put("vod", true).put("poster", it0.poster ?: "").put("seriesKey", key)
            .put("items", items).put("start", ci).put("pos", if (pr0 != null && !pr0.watched) pr0.positionMs else 0L), onDismiss = { castIdx = null }) {
            castIdx = null
            android.widget.Toast.makeText(ctxS, "Reproduciendo en la TV", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    askDl?.let { DownloadDialog(app, it) { askDl = null } }

    @Composable
    fun Poster(m: Modifier) = Box(m.aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF22252D))) {
        if (s.poster != null) AsyncImage(s.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
    @Composable
    fun Info(maxPlot: Int) {
        Text(s.name, color = Color.White, fontSize = if (wide) 22.sp else 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        data?.info?.plot?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.padding(top = 4.dp), color = Color(0xFFBBBBBB), fontSize = 13.sp, lineHeight = 17.sp, maxLines = maxPlot, overflow = TextOverflow.Ellipsis)
        }
        if (data == null && err == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = Accent)
            Text(if (tryN <= 1) "Cargando episodios…" else "El servidor no responde, reintentando… (intento $tryN de 6)",
                Modifier.padding(top = 4.dp), color = Color.Gray, fontSize = 12.sp)
        }
        err?.let {
            Text(it, Modifier.padding(top = 6.dp), color = Accent)
            OutlinedButton({ data = null; attempt++ }, Modifier.tvFocus().focusRequester(first), colors = whiteBtn()) { Text("Reintentar") }
        }
    }
    @Composable
    fun SeasonItem(n: Int, count: Int, m: Modifier) {
        val on = season == n
        Row(m.clip(RoundedCornerShape(8.dp)).background(if (on) Accent.copy(alpha = 0.35f) else Color(0xFF1C1F27))
            .tvFocus().clickable { season = n }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Temporada $n", color = Color.White, fontSize = 14.sp)
            Text("  $count ep.", color = Color.Gray, fontSize = 12.sp)
        }
    }
    @Composable
    fun Episodes(m: Modifier) = LazyColumn(m, state = epState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(list, key = { it.value.url }) { (i, e) ->
            val pr = prog[e.url]
            val watched = pr?.watched == true
            val focusIdx = list.firstOrNull { it.value.url == lastEp }?.index ?: list.firstOrNull()?.index
            Row(Modifier.fillMaxWidth().let { if (i == focusIdx) it.focusRequester(first) else it }
                .clip(RoundedCornerShape(8.dp)).background(Color(0xFF1C1F27)).tvFocus()
                .clickable { seasonSel[s.url] = season; onPlay(all, i, if (pr != null && !watched) pr.positionMs else 0) }
                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // Número del episodio (o ✓ si está visto)
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).background(if (watched) Accent else Color(0xFF2C303A)), contentAlignment = Alignment.Center) {
                    if (watched) Icon(Icons.Default.Check, "Visto", Modifier.size(20.dp), tint = Color.White)
                    else Text("${e.num}", color = Color.White, fontSize = 14.sp)
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(episodeTitle(s.name, e), color = Color.White, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    when {
                        watched -> Text("Visto", color = Accent, fontSize = 12.sp)
                        pr != null && pr.positionMs > NEXT_UP -> {
                            Text("Visto hasta ${fmtTime(pr.positionMs)}", color = Color.Gray, fontSize = 12.sp)
                            if (pr.durationMs > 0) LinearProgressIndicator(progress = { (pr.positionMs.toFloat() / pr.durationMs).coerceIn(0f, 1f) },
                                modifier = Modifier.padding(top = 3.dp).fillMaxWidth(0.6f).height(3.dp), color = Accent, trackColor = Color(0xFF2C303A))
                        }
                        else -> {}
                    }
                }
                if (!app.isTv) IconButton({ castIdx = i }, Modifier.size(40.dp)) { Icon(Icons.Default.Cast, "Ver en la TV", Modifier.size(20.dp), tint = Color.Gray) }
                if (!app.isTv) IconButton({ if (dls[e.url] == null) askDl = all[i] }, Modifier.size(40.dp)) {
                    Icon(if (dls[e.url] == null) Icons.Default.Download else Icons.Default.DownloadDone, "Descargar", Modifier.size(20.dp),
                        tint = if (dls[e.url] == null) Color.Gray else Accent)
                }
                IconButton({
                    scope.launch {
                        app.db.progress().put(Progress(e.url, 0, pr?.durationMs ?: 0, !watched, System.currentTimeMillis(), all[i].title, all[i].poster, key))
                        // Si era el capítulo por el que se iba, "Continuar viendo" pasa al siguiente
                        if (!watched && (pr?.positionMs ?: 0) > 0) putNextUp(app, all, i)
                    }
                }, Modifier.size(40.dp).tvFocus()) {
                    Icon(if (watched) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (watched) "Marcar no visto" else "Marcar visto",
                        Modifier.size(20.dp), tint = Color.Gray)
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Backdrop(s.poster)
    if (wide) {
        // Tele / horizontal: carátula y temporadas a la izquierda; título, sinopsis y capítulos a la derecha
        Row(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
            Column(Modifier.width(if (app.isTv) 200.dp else 170.dp).fillMaxHeight()) {
                Row { IconButton(close, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                IconButton(onFav, Modifier.tvFocus()) { Icon(if (fav) Icons.Default.Star else Icons.Default.StarBorder, if (fav) "Quitar de favoritas" else "Añadir a favoritas", tint = if (fav) Color(0xFFFFC107) else Color.White) } }
                Poster(Modifier.fillMaxWidth())
                LazyColumn(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(seasons) { (n, c) -> SeasonItem(n, c, Modifier.fillMaxWidth()) }
                }
            }
            Column(Modifier.padding(start = 20.dp).weight(1f)) {
                Info(3)
                Spacer(Modifier.height(10.dp))
                Episodes(Modifier.fillMaxSize())
            }
        }
    } else {
        // Móvil vertical: cabecera (carátula + título), temporadas debajo y capítulos a todo el ancho
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 12.dp)) {
            Row { IconButton(close, Modifier.tvFocus()) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
                IconButton(onFav, Modifier.tvFocus()) { Icon(if (fav) Icons.Default.Star else Icons.Default.StarBorder, if (fav) "Quitar de favoritas" else "Añadir a favoritas", tint = if (fav) Color(0xFFFFC107) else Color.White) } }
            Row {
                Poster(Modifier.width(100.dp))
                Column(Modifier.padding(start = 12.dp).weight(1f)) { Info(5) }
            }
            if (seasons.isNotEmpty()) LazyRow(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(seasons) { (n, c) -> SeasonItem(n, c, Modifier) }
            }
            Episodes(Modifier.fillMaxSize())
        }
    }
    }
}

/** Al acabar un capítulo: deja el siguiente sin ver en "Continuar viendo". */
private suspend fun putNextUp(app: App, list: List<PlayItem>, from: Int) {
    if (list[from].seriesKey.isEmpty()) return
    val dao = app.db.progress(); val now = System.currentTimeMillis()
    for (i in from + 1 until list.size) {
        val n = list[i]; val old = dao.get(n.url)
        if (old?.watched == true) continue
        dao.put(if (old != null && old.positionMs > 0) old.copy(updated = now) else Progress(n.url, NEXT_UP, 0, false, now, n.title, n.poster, n.seriesKey))
        return
    }
}

private suspend fun saveProgress(app: App, pr: Progress, list: List<PlayItem>, i: Int) {
    app.db.progress().put(pr)
    if (pr.watched) putNextUp(app, list, i)
}

/** Reproductor de pelis/episodios: controles propios, buffer ajustable, guarda la posición y pasa al siguiente episodio. */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayer(act: MainActivity, app: App, list: List<PlayItem>, start: Int, startPos: Long, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var index by remember { mutableIntStateOf(start) }
    val net = remember { NetStats() }
    fun build(): ExoPlayer {
        // Pelis y series: arranca con 5 s y sigue cargando (también en pausa) hasta 60 s
        val maxMs = 60_000
        val startMs = 5_000
        return ExoPlayer.Builder(act, playerRenderers(act, app.prefs.stereoMix))
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(maxMs, maxMs, startMs, startMs).setTargetBufferBytes(bufferBytes()).build())
            .setAudioAttributes(movieAudio, true).setHandleAudioBecomingNoisy(true)
            .setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(act,
                OkHttpDataSource.Factory(playHttp).setUserAgent(USER_AGENT)).setTransferListener(net)))
            .build().also { it.addAnalyticsListener(net) }
    }
    val player = remember { build() }
    var err by remember { mutableStateOf<String?>(null) }
    var paused by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var controls by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    var sel by remember { mutableIntStateOf(1) } // 0 −10 s, 1 pausa, 2 +30 s, 3 audio, 4 subtítulos, 5 info
    // Mando: sel = -1 es la barra de avance; scrub = posición elegida antes de saltar
    var scrub by remember { mutableStateOf<Long?>(null) }
    var audio by remember { mutableStateOf(false) }
    var subs by remember { mutableStateOf(false) }

    fun progressOf(item: PlayItem, ended: Boolean): Progress {
        val d = player.duration.takeIf { it > 0 } ?: 0
        val p = player.currentPosition
        val watched = ended || (d > 0 && p > d * 0.92)
        return Progress(item.url, if (watched) 0 else p, d, watched, System.currentTimeMillis(), item.title, item.poster, item.seriesKey)
    }
    // Si el formato no se reconoce se prueban alternativas: forzar HLS, o pedir el mismo vídeo como .ts/.m3u8/.mp4/.mkv
    var variant by remember { mutableIntStateOf(0) }
    fun variants(it: PlayItem): List<MediaItem> {
        if (it.src != it.url) return listOf(MediaItem.fromUri(it.src))   // archivo descargado
        val url = it.url
        val base = url.substringBeforeLast('.')
        val hls = androidx.media3.common.MimeTypes.APPLICATION_M3U8
        return listOf(
            MediaItem.fromUri(url),
            MediaItem.Builder().setUri(url).setMimeType(hls).build(),
            MediaItem.fromUri("$base.ts"),
            MediaItem.Builder().setUri("$base.m3u8").setMimeType(hls).build(),
            MediaItem.fromUri("$base.mp4"),
            MediaItem.fromUri("$base.mkv"),
        ).distinctBy { it.localConfiguration?.uri.toString() + it.localConfiguration?.mimeType }
    }
    var startAt by remember { mutableLongStateOf(0L) }
    var started by remember { mutableStateOf(false) }   // este vídeo ha llegado a verse
    var tries by remember { mutableIntStateOf(0) }
    fun load(i: Int, at: Long, v: Int = 0, msg: String? = null) {
        err = msg; variant = v
        if (msg == null) { started = false; tries = 0 }
        if (v == 0) startAt = at
        player.setMediaItem(variants(list[i])[v], at)
        player.prepare(); player.playWhenReady = !paused
    }
    /** Pasa al siguiente episodio (una sola vez aunque se pida dos: p. ej. OK mantenido justo al acabar). */
    fun advance(from: Int) {
        val done = progressOf(list[from], true)
        scope.launch {
            saveProgress(app, done, list, from)
            if (index != from) return@launch
            if (from + 1 >= list.size) { close(); return@launch }
            val at = app.db.progress().get(list[from + 1].url)?.takeIf { !it.watched }?.positionMs ?: 0
            if (index != from) return@launch
            pos = 0; dur = 0
            index = from + 1
            load(index, at)
        }
    }
    /** Corte de red: se vuelve a conectar en el mismo minuto. false si ya se ha intentado demasiado. */
    fun reconnect(): Boolean {
        if (tries >= 6 || list[index].src != list[index].url) return false
        tries++
        val i = index; val at = maxOf(player.currentPosition, 0L); val m = "Se ha cortado la conexión. Reconectando… ($tries/6)"
        err = m
        scope.launch { delay(1500L * tries); if (index == i) load(i, if (started) at else startAt, variant, m) }
        return true
    }
    val listener = remember {
        object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { started = true; err = null }
                if (state == Player.STATE_ENDED) {
                    // "Acaba" mucho antes del final: es un corte del servidor, no el final
                    val d = player.duration
                    if (d > 60_000 && player.currentPosition < d * 0.9 && reconnect()) return
                    advance(index)
                }
            }
            // Llamada, otra app con sonido o auriculares quitados: queda en pausa de verdad
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (playWhenReady == paused) { paused = !playWhenReady; touch++ } }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val c = error.errorCode
                val http = generateSequence(error.cause) { it.cause }.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                // Red caída o servidor que corta a mitad: reconectar donde iba
                val netErr = c == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT || (http != null && started)
                if (netErr && reconnect()) return
                val formatErr = c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                val decodeErr = c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                // Códec del vídeo que ha fallado, para explicarlo
                val vf = player.videoFormat ?: player.currentTracks.groups.firstOrNull { it.type == androidx.media3.common.C.TRACK_TYPE_VIDEO }?.getTrackFormat(0)
                val codec = vf?.let { f -> listOfNotNull(f.sampleMimeType?.substringAfter('/')?.uppercase(), f.codecs, if (f.width > 0) "${f.width}×${f.height}" else null).joinToString(" ") }
                val n = variants(list[index]).size
                if ((formatErr || decodeErr) && variant + 1 < n) {
                    // Otra versión del mismo vídeo (otro contenedor o transcodificada por el servidor)
                    load(index, if (started) maxOf(player.currentPosition, 0L) else startAt, variant + 1, "Probando otro formato… (${variant + 2} de $n)")
                } else err = when {
                    decodeErr -> "No se puede reproducir: este dispositivo no sabe decodificar el vídeo" +
                        (codec?.let { " ($it)" } ?: "") + ". Suele pasar con Xvid/DivX, HEVC de 10 bits o resoluciones 4K en móviles/teles antiguos."
                    http != null -> "No se puede reproducir: el servidor ha respondido con el error $http" + (when (http) { 401, 403 -> " (cuenta sin permiso, caducada o con demasiados aparatos conectados)."; 404 -> " (el vídeo ya no está)."; else -> "." })
                    formatErr -> "No se puede reproducir: el servidor envía este vídeo en un formato no compatible (p. ej. AVI o WMV)."
                    else -> "No se puede reproducir: ${error.errorCodeName}"
                }
            }
        }
    }
    fun togglePause() { paused = !paused; player.playWhenReady = !paused; touch++ }
    // Saltar créditos: en los últimos 30 s de un episodio se ofrece pasar al siguiente
    var skipHidden by remember(index) { mutableStateOf(false) }
    val left = dur - pos
    val nextCard = list[index].seriesKey.isNotEmpty() && index + 1 < list.size && dur > 60_000 && left in 1..30_000 && !skipHidden && err == null
    fun goNext() { if (index + 1 < list.size) advance(index) }
    /** Lo que se guarda al salir o cada 10 s; null si no ha llegado a verse (no se pisa lo que hubiera guardado). */
    fun toSave() = if (started && player.playbackState != Player.STATE_ENDED && player.currentPosition > 5_000) progressOf(list[index], false) else null
    fun seek(d: Long) { player.seekTo((player.currentPosition + d).coerceIn(0, maxOf(0, player.duration))); touch++ }
    DisposableEffect(Unit) {
        act.playing = true
        // Al salir de la app sin ventana flotante: pausa
        @kotlin.OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        val stop: () -> Unit = {
            paused = true; player.playWhenReady = false
            // Se guarda ya: el sistema puede cerrar la app mientras está en segundo plano
            val i = index
            toSave()?.let { pr -> kotlinx.coroutines.GlobalScope.launch { saveProgress(app, pr, list, i) } }
        }
        act.stopPlayback = stop
        player.addListener(listener)
        load(index, startPos)
        if (!app.isTv) act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            val pr = toSave(); val i = index
            @kotlin.OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
            kotlinx.coroutines.GlobalScope.launch { pr?.let { saveProgress(app, it, list, i) } }
            player.removeListener(listener); player.release(); net.release()
            if (act.stopPlayback === stop) { act.playing = false; act.stopPlayback = null }
            if (!app.isTv) act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    // Guarda la posición cada 10 s
    LaunchedEffect(index) { while (true) { delay(10_000); if (player.isPlaying) { tries = 0; toSave()?.let { saveProgress(app, it, list, index) } } } }
    // Tiempo, duración y cargado
    LaunchedEffect(player) { while (true) { pos = player.currentPosition; dur = player.duration.coerceAtLeast(0); buffered = player.bufferedPosition; delay(500) } }
    // Los controles se ocultan a los 5 s (no en pausa)
    LaunchedEffect(controls, touch, paused) { if (controls && !paused) { delay(5_000); controls = false } }
    val pip by act.inPip
    var info by remember { mutableStateOf(false) }
    var infoTxt by remember { mutableStateOf("") }
    LaunchedEffect(info) { while (info) { infoTxt = vodTech(player, net, list[index].url); delay(1000) } }
    BackHandler { close() }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { focus.requestFocus() } }
    // Series: botones de arriba a la derecha (6 = desde el inicio, 7 = siguiente capítulo)
    val isEp = list[index].seriesKey.isNotEmpty()
    val hasNext = index + 1 < list.size
    val topMax = if (hasNext) 7 else 6
    fun act(i: Int) { when (i) { 0 -> seek(-10_000); 1 -> togglePause(); 2 -> seek(30_000); 3 -> { audio = true }; 4 -> { subs = true }
        6 -> { player.seekTo(0); touch++ }; 7 -> if (hasNext) { sel = 1; goNext() }; else -> { info = !info; touch++ } } }
    LaunchedEffect(scrub) { scrub?.let { delay(900); player.seekTo(it); scrub = null } }
    if (audio || subs) TrackDialog(player, if (audio) androidx.media3.common.C.TRACK_TYPE_AUDIO else androidx.media3.common.C.TRACK_TYPE_TEXT) {
        audio = false; subs = false; touch++; scope.launch { delay(150); runCatching { focus.requestFocus() } } }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            // Atrás del mando: salir siempre de la reproducción (se gestiona aquí, antes que nada)
            .onPreviewKeyEvent { e ->
                if (e.nativeKeyEvent.keyCode != android.view.KeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyUp) close()
                true
            }
            .focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                // OK mantenido: cuenta como una sola pulsación (antes podía saltar varios capítulos)
                val ok = e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                if (ok && e.nativeKeyEvent.repeatCount > 0) return@onKeyEvent true
                // Recuadro de siguiente episodio visible: OK salta, ◀ lo cierra
                if (nextCard && !controls) when (e.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> { goNext(); return@onKeyEvent true }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { skipHidden = true; return@onKeyEvent true }
                }
                val wasHidden = !controls
                controls = true; touch++
                when (e.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val dir = if (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                        when {
                            wasHidden -> seek(if (dir < 0) -10_000 else 30_000)
                            sel == -1 -> {
                                // Barra: cada pulsación 10 s; manteniendo pulsado acelera (hasta 5 min por paso)
                                val rep = e.nativeKeyEvent.repeatCount
                                val step = (10_000L * (1 + rep / 3)).coerceAtMost(300_000L)
                                scrub = ((scrub ?: pos) + dir * step).coerceIn(0, maxOf(0, dur))
                            }
                            sel >= 6 -> sel = (sel + dir).coerceIn(6, topMax)
                            else -> sel = (sel + dir).coerceIn(0, 5)
                        }
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> { if (!wasHidden) sel = if (sel == -1 && isEp) 6 else if (sel >= 6) sel else -1; true }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { if (sel >= 6) sel = -1 else if (sel == -1) sel = 1; true }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> {
                        if (!wasHidden) { if (sel == -1) scrub?.let { player.seekTo(it); scrub = null } else act(sel) }; true
                    }
                    android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePause(); true }
                    android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(-10_000); true }
                    android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(30_000); true }
                    android.view.KeyEvent.KEYCODE_MENU, android.view.KeyEvent.KEYCODE_INFO -> { info = !info; true }
                    else -> false
                }
            }
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                controls = !controls; touch++
            }
    ) {
        AndroidView(
            factory = { c -> PlayerView(c).apply { useController = false; keepScreenOn = true; setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS) } },
            update = { it.player = player; it.keepScreenOn = !paused },
            modifier = Modifier.fillMaxSize()
        )
        err?.let { Text(it, Modifier.align(Alignment.Center).background(Color(0xCC1C1F27)).padding(16.dp), color = Color.White) }
        if (info && !pip) Text(infoTxt, Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 12.dp)
            .background(Color(0xCC000000), RoundedCornerShape(8.dp)).padding(12.dp), color = Color.White, fontSize = 13.sp)
        if (paused && !pip) Text("⏸  En pausa · cargado ${(buffered - pos).coerceAtLeast(0) / 1000} s", Modifier.align(Alignment.Center)
            .background(Color(0xCC1C1F27), RoundedCornerShape(8.dp)).padding(16.dp), color = Color.White, fontSize = 18.sp)
        if (nextCard && !pip) {
            val nx = list[index + 1]
            Row(Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = if (controls) 130.dp else 28.dp)
                .width(if (app.isTv) 380.dp else 320.dp)
                .shadow(16.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).background(Color(0xEE15171D))
                .border(2.dp, Color.White, RoundedCornerShape(12.dp))
                .clickable { goNext() }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(70.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Color(0xFF22252D))) {
                    (list[index].cover ?: nx.poster)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Siguiente episodio", color = Color.Gray, fontSize = 12.sp)
                    Text(nx.title.substringAfter(" · "), color = Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Termina en ${(left + 999) / 1000} s", color = Accent, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    LinearProgressIndicator(progress = { (left / 30_000f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(3.dp),
                        color = Accent, trackColor = Color(0xFF2C303A))
                    Text(if (app.isTv) "OK  ▶ Ver ahora   ·   ◀ ocultar" else "Toca para ver ahora", color = Color(0xFFCCCCCC), fontSize = 12.sp)
                }
            }
        }
        if (controls && !pip) {
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x88000000)).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(list[index].title, Modifier.weight(1f).padding(vertical = 8.dp), color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (isEp) {
                    // Solo icono; con el mando, el elegido en rojo y su nombre debajo
                    @Composable
                    fun TopBtn(i: Int, ic: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
                        val on = app.isTv && sel == i
                        Box(Modifier.padding(start = 8.dp)) {
                            FilledIconButton({ sel = i; act(i) }, Modifier.size(39.dp)
                                .border(if (on) 2.dp else 0.dp, if (on) Color.White else Color.Transparent, androidx.compose.foundation.shape.CircleShape),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (on) Accent else Color(0xCC1C1F27), contentColor = Color.White)) {
                                Icon(ic, label, Modifier.size(22.dp))
                            }
                            if (on) Text(label, Modifier.align(Alignment.TopEnd).offset(y = 46.dp).wrapContentSize(Alignment.TopEnd, unbounded = true)
                                .background(Color(0xCC000000), RoundedCornerShape(5.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                                color = Color.White, fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                    TopBtn(6, Icons.Default.SkipPrevious, "Desde el inicio")
                    if (hasNext) TopBtn(7, Icons.Default.SkipNext, "Siguiente capítulo")
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xAA000000)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                // Barra de avance (en el móvil se arrastra); la parte clara es lo ya cargado
                var dragging by remember { mutableStateOf<Float?>(null) }
                Box(Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(progress = { if (dur > 0) (buffered.toFloat() / dur).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth().align(Alignment.Center).height(3.dp), color = Color(0x88FFFFFF), trackColor = Color(0x33FFFFFF))
                    Slider(
                        value = dragging ?: if (dur > 0) (scrub ?: pos).toFloat() / dur else 0f,
                        onValueChange = { dragging = it; touch++ },
                        onValueChangeFinished = { dragging?.let { player.seekTo((it * dur).toLong()) }; dragging = null },
                        enabled = !app.isTv && dur > 0,
                        modifier = if (app.isTv && sel == -1) Modifier.border(2.dp, Accent, RoundedCornerShape(12.dp)) else Modifier,
                        colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color.Transparent,
                            disabledThumbColor = Accent, disabledActiveTrackColor = Accent, disabledInactiveTrackColor = Color.Transparent)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((scrub?.let { "➜ ${fmtTime(it)}" } ?: fmtTime(pos)) + " / ${fmtTime(dur)}   ·   cargado ${(buffered - pos).coerceAtLeast(0) / 1000} s", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    listOf(Icons.Default.Replay10, if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, Icons.Default.Forward30, Icons.Default.Audiotrack, Icons.Default.ClosedCaption, Icons.Default.Info)
                        .forEachIndexed { i, ic ->
                            val on = app.isTv && sel == i
                            FilledIconButton({ sel = i; act(i) }, Modifier.padding(start = 8.dp).size(39.dp),
                                colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (on) Accent else Color(0xCC1C1F27), contentColor = Color.White)) {
                                Icon(ic, null, Modifier.size(22.dp))
                            }
                        }
                }
                if (app.isTv) Text(if (sel >= 6) "Arriba: ◀ ▶ elegir · OK pulsar · ▼ volver a la barra" else if (sel == -1) "Barra: ◀ ▶ mover (mantén para ir más rápido) · OK o espera para saltar · ▼ botones" + (if (isEp) " · ▲ inicio / siguiente capítulo" else "") else "▲ barra de avance · ◀ ▶ elegir botón · OK pulsar", color = Color.Gray, fontSize = 12.sp)
            }
        }
    }
}

/** Bloque de información técnica (como en TV en directo). */
@OptIn(UnstableApi::class)
private fun vodTech(p: ExoPlayer, net: NetStats, url: String): String {
    fun codec(m: String?) = m?.substringAfter('/')?.uppercase() ?: "?"
    val v = p.videoFormat; val a = p.audioFormat
    val sb = StringBuilder()
    sb.append(if (v != null) "Vídeo: ${v.width}×${v.height} ${codec(v.sampleMimeType)}" +
        (if (v.frameRate > 0) " ${"%.0f".format(v.frameRate)} fps" else "") + (if (v.bitrate > 0) " · ${v.bitrate / 1000} kbps" else "") else "Vídeo: —")
    sb.append("\n").append(if (a != null) "Audio: ${codec(a.sampleMimeType)} ${a.channelCount} canales" + (a.language?.let { " · $it" } ?: "") else "Audio: —")
    val buf = (p.bufferedPosition - p.currentPosition).coerceAtLeast(0) / 1000.0
    sb.append("\nBuffer: ${"%.1f".format(buf)} s de 60 s")
    net.tick(url)
    sb.append("\n").append(net.summary())
    return sb.toString()
}

/** Elegir pista de audio o de subtítulos de la peli o episodio. */
@OptIn(UnstableApi::class)
@Composable
private fun TrackDialog(player: ExoPlayer, type: Int, close: () -> Unit) {
    val text = type == androidx.media3.common.C.TRACK_TYPE_TEXT
    data class T(val group: androidx.media3.common.TrackGroup?, val index: Int, val label: String, val selected: Boolean)
    val tracks = remember {
        val out = ArrayList<T>()
        val groups = player.currentTracks.groups.filter { it.type == type }
        if (text) out += T(null, 0, "Desactivados", groups.none { g -> (0 until g.length).any { g.isTrackSelected(it) } })
        groups.forEach { g ->
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                val lang = f.language?.let { java.util.Locale(it).getDisplayLanguage(java.util.Locale("es")).replaceFirstChar { c -> c.uppercase() } }
                val codec = if (text) null else f.sampleMimeType?.substringAfter('/')?.uppercase()
                val parts = listOfNotNull(f.label, lang, codec, if (!text && f.channelCount > 0) "${f.channelCount} canales" else null,
                    if (text && (f.selectionFlags and androidx.media3.common.C.SELECTION_FLAG_FORCED) != 0) "forzados" else null)
                out += T(g.mediaTrackGroup, i, parts.joinToString(" · ").ifBlank { "Pista ${out.size + 1}" }, g.isTrackSelected(i))
            }
        }
        out
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { first.requestFocus() } }
    AlertDialog(
        onDismissRequest = close,
        icon = { Icon(if (text) Icons.Default.ClosedCaption else Icons.Default.Audiotrack, null) },
        title = { Text(if (text) "Subtítulos" else "Pista de audio") },
        text = {
            val view = androidx.compose.ui.platform.LocalView.current
            LaunchedEffect(Unit) { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f) }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (tracks.size <= (if (text) 1 else 0)) Text(if (text) "Este vídeo no trae subtítulos." else "Este vídeo no tiene pistas de audio para elegir.")
                val focusIdx = tracks.indexOfFirst { it.selected }.coerceAtLeast(0)
                tracks.forEachIndexed { i, t ->
                    Row(Modifier.fillMaxWidth().let { if (i == focusIdx) it.focusRequester(first) else it }.tvFocus().clickable {
                        val b = player.trackSelectionParameters.buildUpon()
                        if (t.group == null) b.setTrackTypeDisabled(type, true).clearOverridesOfType(type)
                        else b.setTrackTypeDisabled(type, false).setOverrideForType(androidx.media3.common.TrackSelectionOverride(t.group, t.index))
                        player.trackSelectionParameters = b.build()
                        close()
                    }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(t.selected, null, colors = RadioButtonDefaults.colors(selectedColor = Accent))
                        Text(t.label, color = Color.White)
                    }
                }
            }
        },
        confirmButton = { TextButton(close, Modifier.tvFocus(), colors = whiteBtn()) { Text("Cerrar") } },
        containerColor = Color(0xB31C1F27), iconContentColor = Accent, titleContentColor = Color.White, textContentColor = Color(0xFFDDDDDD)
    )
}

/** Aviso previo con el tamaño del archivo y el espacio libre; al aceptar, empieza la descarga. */
@Composable
fun DownloadDialog(app: App, it: PlayItem, close: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf<Long?>(null) }
    var checked by remember { mutableStateOf(false) }
    val free = remember { Downloads.free(ctx) }
    val hls = it.url.substringBefore('?').endsWith(".m3u8", true)
    LaunchedEffect(it.url) { if (!hls) size = Downloads.remoteSize(it.url); checked = true }
    val tooBig = size != null && free in 0 until (size!! + 200L * 1048576)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Descargar para ver sin conexión") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(it.title, color = Color.White)
                when {
                    hls -> Text("Este vídeo es una emisión por segmentos (HLS) y no se puede descargar.", color = Accent)
                    !checked -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Accent); Text("  Consultando tamaño…")
                    }
                    else -> {
                        Text("Tamaño del archivo: " + (size?.let { s -> Downloads.human(s) } ?: "desconocido (el servidor no lo indica)"),
                            fontSize = 16.sp, color = Color.White)
                        Text("Espacio libre en el móvil: ${Downloads.human(free)}", color = Color.Gray)
                        if (tooBig) Text("No hay espacio suficiente.", color = Accent)
                        Text("Usa la conexión de la lista mientras baja (mejor con wifi). Puedes ver el avance en la notificación y en Descargas.",
                            color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                scope.launch {
                    runCatching {
                        val (dm, path) = Downloads.start(ctx, it.url, it.title)
                        app.db.downloads().put(Download(it.url, it.title, it.poster, it.seriesKey, dm, path, size ?: 0, System.currentTimeMillis()))
                    }.onSuccess { android.widget.Toast.makeText(ctx, "Descarga iniciada", android.widget.Toast.LENGTH_SHORT).show() }
                        .onFailure { e -> android.widget.Toast.makeText(ctx, "No se pudo descargar: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
                    close()
                }
            }, enabled = checked && !hls && !tooBig) { Text("Descargar") }
        },
        dismissButton = { TextButton(close) { Text("Cancelar") } }
    )
}

/** Descargas del móvil: ver sin conexión y borrar. */
@Composable
fun DownloadsScreen(act: MainActivity, app: App, back: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val list by app.db.downloads().all().collectAsState(null)
    var states by remember { mutableStateOf<Map<Long, Downloads.State>>(emptyMap()) }
    var playing by remember { mutableStateOf<PlayItem?>(null) }
    var resumeAt by remember { mutableLongStateOf(0L) }
    var confirm by remember { mutableStateOf<Download?>(null) }
    LaunchedEffect(list) {
        while (true) {
            val l = list ?: emptyList()
            states = Downloads.states(ctx, l.map { it.dmId })
            delay(if (states.values.any { !it.ok && !it.failed }) 1000 else 5000)
        }
    }
    playing?.let { p -> VodPlayer(act, app, listOf(p), 0, resumeAt) { playing = null }; return }
    BackHandler { back() }
    confirm?.let { d ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("¿Borrar descarga?") },
            text = { Text("${d.title}\nSe libera ${Downloads.human(maxOf(d.size, java.io.File(d.path).length()))}.") },
            confirmButton = { TextButton({ scope.launch { Downloads.delete(ctx, app.db, d) }; confirm = null }) { Text("Borrar", color = Accent) } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancelar") } })
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") }
            Text("Descargas", color = Color.White, fontSize = 20.sp, modifier = Modifier.weight(1f))
            Text("Libre: ${Downloads.human(Downloads.free(ctx))}  ", color = Color.Gray, fontSize = 12.sp)
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(Accent))
        val l = list ?: return@Column
        if (l.isEmpty()) Text("No hay descargas. Pulsa \"Descargar\" en una película o en el icono ⬇ de un episodio.",
            Modifier.padding(16.dp), color = Color.Gray)
        LazyColumn(contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(l, key = { it.url }) { d ->
                val st = states[d.dmId]
                val fileLen = java.io.File(d.path).length()
                val ok = st?.ok == true || (st == null && d.size > 0 && fileLen >= d.size)
                val total = (st?.total?.takeIf { it > 0 } ?: d.size)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF1C1F27))
                    .clickable(enabled = ok) {
                        scope.launch {
                            resumeAt = app.db.progress().get(d.url)?.takeIf { !it.watched }?.positionMs ?: 0
                            playing = PlayItem(d.title, d.url, d.poster, d.seriesKey, android.net.Uri.fromFile(java.io.File(d.path)).toString())
                        }
                    }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(56.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Color(0xFF22252D))) {
                        if (d.poster != null) AsyncImage(d.poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(d.title, color = Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        when {
                            ok -> Text("Descargada · ${Downloads.human(maxOf(fileLen, total))} · toca para ver", color = Accent, fontSize = 12.sp)
                            st == null || st.failed -> Text("Falló la descarga (o se canceló). Bórrala y vuelve a intentarlo.", color = Accent, fontSize = 12.sp)
                            else -> {
                                val pct = if (total > 0) st.done.toFloat() / total else 0f
                                Text(when (st.status) {
                                    android.app.DownloadManager.STATUS_PAUSED -> "En pausa (esperando conexión)"
                                    android.app.DownloadManager.STATUS_PENDING -> "En cola…"
                                    else -> "Descargando ${Downloads.human(st.done)} de ${if (total > 0) Downloads.human(total) else "?"}"
                                }, color = Color.Gray, fontSize = 12.sp)
                                LinearProgressIndicator(progress = { pct.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(4.dp),
                                    color = Accent, trackColor = Color(0xFF2C303A))
                            }
                        }
                    }
                    IconButton({ confirm = d }) { Icon(Icons.Default.Delete, "Borrar", tint = Color.Gray) }
                }
            }
        }
    }
}

/** Fondo de ficha: la carátula ampliada, desenfocada y oscurecida a pantalla completa. */
@Composable
private fun Backdrop(url: String?) {
    if (url == null) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Se pide la imagen diminuta y se estira: queda desenfocada en cualquier Android (y en 12+ además con blur real)
    val req = remember(url) {
        coil.request.ImageRequest.Builder(ctx).data(url).size(24, 36).precision(coil.size.Precision.EXACT).memoryCacheKey("bd:$url").build()
    }
    Box(Modifier.fillMaxSize()) {
        AsyncImage(req, null, Modifier.fillMaxSize().let { if (android.os.Build.VERSION.SDK_INT >= 31) it.blur(24.dp) else it },
            contentScale = ContentScale.Crop, alpha = 0.75f)
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
            listOf(Color(0x99000000), Color(0xCC0B0C10), Color(0xFA0B0C10)))))
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(
            listOf(Color(0x880B0C10), Color.Transparent))))
    }
}
