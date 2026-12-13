package com.carpio.tv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carpio.tv.App
import com.carpio.tv.data.Playlist
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

fun fmtDate(ms: Long, withTime: Boolean = true): String =
    SimpleDateFormat(if (withTime) "dd/MM/yyyy HH:mm" else "dd/MM/yyyy", Locale("es")).format(Date(ms))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(app: App, go: (Screen) -> Unit) {
    val lists by app.db.playlists().all().collectAsState(initial = null)
    var toDelete by remember { mutableStateOf<Playlist?>(null) }
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("CarpioTV", fontWeight = FontWeight.Bold, color = Accent) },
                actions = { IconButton({ go(Screen.Settings) }) { Icon(Icons.Default.Settings, "Ajustes") } }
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
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp)) {
            items(l ?: emptyList(), key = { it.id }) { p ->
                var menu by remember { mutableStateOf(false) }
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { go(Screen.Browse(p.id)) }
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
                            if (p.type == "XTREAM" && p.expDate > 0) {
                                val expired = p.expDate * 1000 < System.currentTimeMillis()
                                Text(
                                    "Caduca: ${fmtDate(p.expDate * 1000, false)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (expired) Accent else Color(0xFF81C784)
                                )
                            }
                        }
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Opciones") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Editar") }, { menu = false; go(Screen.Edit(p.id)) })
                                if (p.type == "XTREAM")
                                    DropdownMenuItem({ Text("Info de la cuenta") }, { menu = false; go(Screen.Account(p.id)) })
                                DropdownMenuItem({ Text("Borrar") }, { menu = false; toDelete = p })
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
                    scope.launch { app.db.channels().clear(p.id); app.db.playlists().delete(p.id) }
                    toDelete = null
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton({ toDelete = null }) { Text("Cancelar") } }
        )
    }
}
