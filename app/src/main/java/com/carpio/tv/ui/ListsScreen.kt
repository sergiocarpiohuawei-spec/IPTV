package com.carpio.tv.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carpio.tv.App
import com.carpio.tv.data.Playlist
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private var lastUpdateCheck = 0L
private var updateSeen = false

fun fmtDate(ms: Long, withTime: Boolean = true): String =
    SimpleDateFormat(if (withTime) "dd/MM/yyyy HH:mm" else "dd/MM/yyyy", Locale("es")).format(Date(ms))

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ListsScreen(app: App, go: (Screen) -> Unit) {
    val lists by app.lists.collectAsState()
    var toDelete by remember { mutableStateOf<Playlist?>(null) }
    var sendingLists by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    // Comprobación silenciosa al abrir y cada vez que se vuelve a la app: marca el icono si hay versión nueva
    var hasUpdate by remember { mutableStateOf(updateSeen) }
    val life = androidx.compose.ui.platform.LocalContext.current as androidx.activity.ComponentActivity
    LaunchedEffect(Unit) {
        life.lifecycle.currentStateFlow.collect { st ->
            val now = android.os.SystemClock.elapsedRealtime()
            // Como mucho cada 2 minutos: GitHub limita las consultas por hora
            if (st == androidx.lifecycle.Lifecycle.State.RESUMED && !hasUpdate && (lastUpdateCheck == 0L || now - lastUpdateCheck > 120_000)) {
                runCatching { com.carpio.tv.data.checkUpdate() }
                    .onSuccess { lastUpdateCheck = now; hasUpdate = it.versionCode > com.carpio.tv.BuildConfig.VERSION_CODE; updateSeen = hasUpdate }
            }
        }
    }
    if (showUpdate) AlertDialog(
        onDismissRequest = { showUpdate = false },
        text = { Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { UpdateSection(auto = true) } },
        confirmButton = { TextButton({ showUpdate = false }) { Text("Cerrar") } }
    )
    val l0 = lists
    if (sendingLists) SendListsDialog(l0 ?: emptyList()) { sendingLists = false }
    val scope = rememberCoroutineScope()
    // Consulta la caducidad de las listas con cuenta (una vez por apertura)
    var checked by remember { mutableStateOf(setOf<Long>()) }
    LaunchedEffect(lists) {
        lists?.filter { it.id !in checked && app.repo.xtreamOf(it) != null }?.forEach {
            checked = checked + it.id
            launch { app.repo.updateExpiry(it) }
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    // Si la versión no cabe al lado del logo, pasa debajo (nunca letra a letra)
                    if (app.isTv) FlowRow(verticalArrangement = Arrangement.Center) {
                        AppBrand()
                        Text("  v${com.carpio.tv.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = Color.Gray,
                            maxLines = 1, softWrap = false)
                    }
                    // Móvil: versión debajo del logo, alineada a la derecha (termina donde acaba "TV")
                    else Column(Modifier.width(IntrinsicSize.Max)) {
                        AppBrand()
                        Text("v${com.carpio.tv.BuildConfig.VERSION_NAME}", Modifier.align(Alignment.End),
                            style = MaterialTheme.typography.bodySmall, color = Color.Gray, maxLines = 1, softWrap = false,
                            fontSize = 11.sp, lineHeight = 12.sp)
                    }
                },
                actions = {
                    if (app.isTv) IconButton({ go(Screen.Receiver) }) { Icon(Icons.Default.CastConnected, "Modo receptor") }
                    else IconButton({ sendingLists = true }) { Icon(Icons.Default.Upload, "Enviar o recibir listas") }
                    if (!app.isTv) IconButton({ go(Screen.Downloads(null)) }) { Icon(Icons.Default.DownloadForOffline, "Descargas") }
                    IconButton({ showUpdate = true }) {
                        BadgedBox(badge = { if (hasUpdate) Badge() }) { Icon(Icons.Default.SystemUpdate, "Buscar actualizaciones") }
                    }
                    IconButton({ go(Screen.Settings) }) { Icon(Icons.Default.Settings, "Ajustes") }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { go(Screen.Edit(null)) },
                icon = { Icon(Icons.Default.Add, null) }, text = { Text("Añadir lista") }
            )
        }
    ) { pad ->
        val l = lists
        if (l != null && l.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("Añade tu primera lista M3U o cuenta Xtream", color = Color.Gray)
            }
        }
        Column(Modifier.padding(pad).topDivider().fillMaxSize()) { CastBar()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
            items(l ?: emptyList(), key = { it.id }) { p ->
                var menu by remember { mutableStateOf(false) }
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp).tvFocus()
                        .combinedClickable(onLongClick = { menu = true }) { go(Screen.Home(p.id)) }
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (p.type == "XTREAM") Icons.Default.Dns else Icons.Default.List, null, tint = Accent)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (p.lastUpdated > 0) "Actualizada: ${fmtDate(p.lastUpdated)}" else "Sin cargar",
                                style = MaterialTheme.typography.bodySmall, color = Color.Gray
                            )
                            if (app.repo.xtreamOf(p) != null) {
                                val (txt, col) = expiryText(p.expDate)
                                Text(txt, style = MaterialTheme.typography.bodySmall, color = col)
                            }
                        }
                        Box {
                            IconButton({ menu = true }, Modifier.tvFocus()) { Icon(Icons.Default.MoreVert, "Opciones") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Editar") }, { menu = false; go(Screen.Edit(p.id)) })
                                if (app.repo.xtreamOf(p) != null)
                                    DropdownMenuItem({ Text("Info de la cuenta") }, { menu = false; go(Screen.Account(p.id)) })
                                DropdownMenuItem({ Text("Borrar") }, { menu = false; toDelete = p })
                            }
                        }
                    }
                }
            }
        }
        }
    }
    toDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Borrar lista") },
            text = { Text("¿Borrar \"${p.name}\"?") },
            confirmButton = {
                TextButton({
                    scope.launch {
                        // Borrar también su catálogo de pelis/series y sus fijos (si no, quedan ocupando espacio)
                        app.db.channels().clear(p.id); app.db.vod().clear(p.id, listOf("movie", "series", "episode"))
                        app.db.pinned().clear(p.id); app.db.favs().clear(p.id); app.db.playlists().delete(p.id)
                    }
                    toDelete = null
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton({ toDelete = null }) { Text("Cancelar") } }
        )
    }
}

fun expiryText(exp: Long): Pair<String, Color> {
    if (exp <= 0) return "Caducidad: sin fecha / ilimitada" to Color.Gray
    val days = ((exp * 1000 - System.currentTimeMillis()) / 86_400_000L)
    val d = fmtDate(exp * 1000, false)
    return when {
        exp * 1000 < System.currentTimeMillis() -> "CADUCADA el $d" to Accent
        days < 7 -> "Caduca el $d (quedan $days días)" to Color(0xFFFFB74D)
        else -> "Caduca el $d (quedan $days días)" to Color(0xFF81C784)
    }
}
