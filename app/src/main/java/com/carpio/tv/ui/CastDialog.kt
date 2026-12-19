package com.carpio.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.carpio.tv.data.*
import kotlinx.coroutines.launch

@Composable
fun CastDialog(channel: Channel, onDismiss: () -> Unit, onSent: () -> Unit) = CastDialog(channel.name, channel.url, null, onDismiss, onSent)

/** Busca TVs en la wifi y envía el canal (o la peli). onSent se llama tras enviarlo con éxito. */
@Composable
fun CastDialog(name: String, url: String, extra: org.json.JSONObject?, onDismiss: () -> Unit, onSent: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val targets = remember { mutableStateListOf<CastTarget>() }
    var sending by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var manualIp by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        val d = CastDiscovery(ctx) { t -> if (targets.none { it.key == t.key }) targets += t }
        d.start()
        onDispose { d.stop() }
    }
    fun send(t: CastTarget) {
        sending = t.name; error = null
        scope.launch {
            runCatching { castTo(t, url, name, extra?.let { org.json.JSONObject(it.toString()) }) }
                .onSuccess { activeCast.value = t; onSent() }
                .onFailure { error = "No se pudo enviar a ${t.name}: ${it.message}"; sending = null }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Cast, null) },
        title = { Text("Enviar a TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                if (sending != null) {
                    Row { CircularProgressIndicator(Modifier.size(20.dp)); Text("  Enviando a $sending…") }
                } else {
                    if (targets.isEmpty()) Row {
                        CircularProgressIndicator(Modifier.size(20.dp)); Text("  Buscando TVs en la wifi…")
                    }
                    targets.forEach { t ->
                        ListItem(
                            headlineContent = { Text(t.name) },
                            supportingContent = {
                                Text(if (t is CastTarget.Carpio) "CarpioTV (Fire TV)" else "DLNA (LG / Smart TV)")
                            },
                            leadingContent = { Icon(Icons.Default.Tv, null, tint = Accent) },
                            modifier = Modifier.clickable { send(t) }
                        )
                    }
                    HorizontalDivider()
                    Text("¿No aparece el Fire TV? Escribe su IP (la ves en CarpioTV de la tele):",
                        style = MaterialTheme.typography.bodySmall)
                    Row {
                        OutlinedTextField(manualIp, { manualIp = it }, singleLine = true,
                            placeholder = { Text("192.168.1.50") }, modifier = Modifier.weight(1f))
                        TextButton({ send(CastTarget.Carpio("Fire TV ${manualIp.trim()}", manualIp.trim(), RECEIVER_PORT)) },
                            enabled = manualIp.isNotBlank()) { Text("Enviar") }
                    }
                }
                error?.let { Text(it, color = Accent) }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cerrar") } }
    )
}

/** Franja "En TV: …" con botón Desconectar mientras hay algo enviado a una TV. */
@Composable
fun CastBar() {
    val t = activeCast.value ?: return
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF3A1416)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Cast, null, tint = Accent)
        Text("  En TV: ${t.name}", Modifier.weight(1f), maxLines = 1)
        TextButton({
            activeCast.value = null
            scope.launch { runCatching { castStop(t) } }
        }, Modifier.tvFocus()) { Text("Desconectar") }
    }
}
