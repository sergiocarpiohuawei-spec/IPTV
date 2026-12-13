package com.carpio.tv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.carpio.tv.App
import com.carpio.tv.data.AccountInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(app: App, id: Long, back: () -> Unit) {
    var info by remember { mutableStateOf<AccountInfo?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        val p = app.db.playlists().get(id) ?: return@LaunchedEffect
        runCatching { app.repo.accountInfo(p) }
            .onSuccess { info = it }.onFailure { err = it.message ?: "Error" }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { AppBrand(showName = false); Text("  " + "Info de la cuenta") } },
            navigationIcon = { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } })
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val i = info
            when {
                err != null -> Text("No se pudo obtener la información: $err")
                i == null -> CircularProgressIndicator()
                else -> {
                    Row2("Estado", i.status)
                    Row2("Caducidad", if (i.expDate > 0) fmtDate(i.expDate * 1000, false) else "Sin caducidad")
                    Row2("Conexiones máximas", i.maxConnections)
                    Row2("Conexiones activas", i.activeConnections)
                    if (i.created > 0) Row2("Creada", fmtDate(i.created * 1000, false))
                    Row2("Prueba", if (i.isTrial) "Sí" else "No")
                }
            }
        }
    }
}

@Composable
private fun Row2(k: String, v: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(v, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.secondary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(app: App, back: () -> Unit) {
    var buf by remember { mutableFloatStateOf(app.prefs.bufferSeconds.toFloat()) }
    Scaffold(topBar = {
        TopAppBar(title = { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { AppBrand(showName = false); Text("  " + "Ajustes") } },
            navigationIcon = { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } })
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp)) {
            Text("Buffer: ${buf.toInt()} segundos", style = MaterialTheme.typography.titleMedium)
            Text("Más buffer = menos cortes, pero tarda más en arrancar el canal.",
                style = MaterialTheme.typography.bodySmall)
            Slider(buf, { buf = it; app.prefs.bufferSeconds = it.toInt() }, valueRange = 1f..60f, steps = 58)
            // Botones para el mando de la tele (y también útiles en el móvil)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun set(v: Int) { val c = v.coerceIn(1, 60); buf = c.toFloat(); app.prefs.bufferSeconds = c }
                OutlinedButton({ set(buf.toInt() - 1) }, Modifier.tvFocus()) { Text("−") }
                OutlinedButton({ set(buf.toInt() + 1) }, Modifier.tvFocus()) { Text("+") }
                listOf(3, 10, 30, 60).forEach { v -> TextButton({ set(v) }, Modifier.tvFocus()) { Text("${v}s") } }
            }
            Spacer(Modifier.height(24.dp))
            Text("Relación de aspecto por defecto", style = MaterialTheme.typography.titleMedium)
            var asp by remember { mutableIntStateOf(app.prefs.aspectMode) }
            listOf("Ajustar", "Rellenar", "Zoom").forEachIndexed { i, label ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { asp = i; app.prefs.aspectMode = i }) {
                    RadioButton(asp == i, { asp = i; app.prefs.aspectMode = i })
                    Text(label)
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("El formato de emisión (MPEG-TS / HLS) se elige en cada lista Xtream.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
