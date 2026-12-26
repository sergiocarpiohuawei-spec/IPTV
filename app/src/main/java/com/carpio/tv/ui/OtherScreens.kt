package com.carpio.tv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.carpio.tv.App
import kotlinx.coroutines.launch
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
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState())) {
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
            var mix by remember { mutableStateOf(app.prefs.stereoMix) }
            Row(Modifier.fillMaxWidth().tvFocus().clickable { mix = !mix; app.prefs.stereoMix = mix },
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Voces claras (mezclar 5.1 a estéreo)", style = MaterialTheme.typography.titleMedium)
                    Text("Si en algún canal, peli o serie se oye la música pero no las voces, déjalo activado. Desactívalo solo si tienes barra de sonido o equipo 5.1.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(mix, null)
            }
            Spacer(Modifier.height(24.dp))
            Text("Relación de aspecto por defecto", style = MaterialTheme.typography.titleMedium)
            var asp by remember { mutableIntStateOf(app.prefs.aspectMode) }
            listOf("Ajustar", "Rellenar", "Zoom").forEachIndexed { i, label ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().tvFocus().clickable { asp = i; app.prefs.aspectMode = i }) {
                    RadioButton(asp == i, null, Modifier.padding(8.dp))
                    Text(label)
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("El formato de emisión (MPEG-TS / HLS) se elige en cada lista Xtream.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Ajustes → Buscar actualizaciones (descarga desde GitHub e instala). */
@Composable
fun UpdateSection(auto: Boolean = false) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<com.carpio.tv.data.UpdateInfo?>(null) }
    var prog by remember { mutableStateOf<Float?>(null) }
    val current = com.carpio.tv.BuildConfig.VERSION_CODE
    Text("Actualizaciones", style = MaterialTheme.typography.titleMedium)
    Text("Versión instalada: v${com.carpio.tv.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val search: () -> Unit = {
            msg = "Buscando…"; info = null
            scope.launch {
                runCatching { com.carpio.tv.data.checkUpdate() }
                    .onSuccess {
                        if (it.versionCode > current) { info = it; msg = "Nueva versión v${it.versionName} disponible.\n\nNovedades:\n${it.notes}" }
                        else msg = "Ya tienes la última versión."
                    }
                    .onFailure { msg = "No se pudo comprobar: ${it.message}" }
            }
        }
        // Desde el icono de la pantalla principal busca solo, sin tener que pulsar
        LaunchedEffect(Unit) { if (auto) search() }
        OutlinedButton(search, Modifier.fillMaxWidth().tvFocus(), enabled = prog == null) { Text("Buscar actualizaciones") }
        val found = info
        if (found != null) Button({
            prog = 0f
            scope.launch {
                runCatching { com.carpio.tv.data.downloadAndInstall(ctx, found.ref) { prog = it } }
                    .onSuccess { msg = "Pulsa Instalar en la ventana de Android."; prog = null }
                    .onFailure { msg = "Error al descargar: ${it.message}"; prog = null }
            }
        }, Modifier.fillMaxWidth().tvFocus(), enabled = prog == null) { Text("Descargar e instalar") }
    }
    prog?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
    msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
    Text("Si es la primera vez, Android pedirá permitir instalar apps desde CarpioTV.",
        style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color.Gray)
}
