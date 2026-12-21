package com.carpio.tv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.carpio.tv.App
import com.carpio.tv.data.Playlist
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(app: App, id: Long?, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var existing by remember { mutableStateOf<Playlist?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var format by remember { mutableStateOf("ts") }
    var showPass by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (id != null) app.db.playlists().get(id)?.let {
            existing = it; name = it.name; url = it.url; server = it.server
            user = it.username; pass = it.password; format = it.streamFormat
            tab = if (it.type == "XTREAM") 1 else 0
        }
    }
    val detected = if (tab == 0) app.repo.detectXtream(url) else null
    val valid = name.isNotBlank() && if (tab == 0) url.isNotBlank()
        else server.isNotBlank() && user.isNotBlank() && pass.isNotBlank()

    Scaffold(topBar = {
        TopAppBar(
            title = { Row(verticalAlignment = Alignment.CenterVertically) { AppBrand(showName = false); Text(if (id == null) "  Nueva lista" else "  Editar lista") } },
            navigationIcon = { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás") } }
        )
    }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TabRow(tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Enlace M3U") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Xtream Codes") })
            }
            OutlinedTextField(name, { name = it }, label = { Text("Nombre de la lista") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            if (tab == 0) {
                OutlinedTextField(url, { url = it }, label = { Text("URL M3U / M3U8") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth())
                if (detected != null) Card {
                    Column(Modifier.padding(12.dp)) {
                        Text("Se ha detectado un servidor Xtream (${detected.first}, usuario ${detected.second}).")
                        Text("Usar Xtream permite ver la info de la cuenta y la caducidad.",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton({
                            server = detected.first; user = detected.second; pass = detected.third; tab = 1
                        }) { Text("Convertir a Xtream") }
                    }
                }
            } else {
                OutlinedTextField(server, { server = it }, label = { Text("Servidor (http://host:puerto)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(user, { user = it }, label = { Text("Usuario") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pass, { pass = it }, label = { Text("Contraseña") }, singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton({ showPass = !showPass }) { Text(if (showPass) "Ocultar" else "Ver") } },
                    modifier = Modifier.fillMaxWidth())
                Text("Formato de emisión")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(format == "ts", { format = "ts" }); Text("MPEG-TS")
                    Spacer(Modifier.width(16.dp))
                    RadioButton(format == "m3u8", { format = "m3u8" }); Text("HLS (m3u8)")
                }
            }
            Button(
                onClick = {
                    val p = Playlist(
                        id = existing?.id ?: 0, name = name.trim(),
                        type = if (tab == 0) "M3U" else "XTREAM",
                        url = url.trim(), server = server.trim(), username = user.trim(), password = pass,
                        streamFormat = format, lastUpdated = existing?.lastUpdated ?: 0, expDate = existing?.expDate ?: 0
                    )
                    scope.launch {
                        if (existing == null) app.db.playlists().insert(p) else app.db.playlists().update(p)
                        back()
                    }
                },
                enabled = valid, modifier = Modifier.fillMaxWidth()
            ) { Text("Guardar") }
        }
    }
}
