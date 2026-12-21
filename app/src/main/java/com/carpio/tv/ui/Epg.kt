package com.carpio.tv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carpio.tv.App
import com.carpio.tv.data.Program
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Qué echan ahora y después en [url]. Si el proveedor no manda guía no se dibuja nada: ni hueco ni aviso. */
@Composable
fun EpgInfo(url: String?, modifier: Modifier = Modifier, size: TextUnit = 14.sp, next: Boolean = true) {
    val repo = (LocalContext.current.applicationContext as App).repo
    var list by remember(url) { mutableStateOf(url?.let { repo.epgCached(it) } ?: emptyList()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        delay(1_200)   // pasando canales deprisa no se pregunta por cada uno
        while (true) { list = repo.epg(url); now = System.currentTimeMillis() / 1000; delay(30_000) }
    }
    val cur = list.firstOrNull { now in it.start until it.stop }
    val nx = list.firstOrNull { it.start >= (cur?.stop ?: now) }
    if (cur == null && (nx == null || !next)) return
    val hm = remember { SimpleDateFormat("HH:mm", Locale("es")) }
    fun t(s: Long) = hm.format(Date(s * 1000))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        cur?.let {
            Text("${t(it.start)} – ${t(it.stop)}  ${it.title}", color = Color.White, fontSize = size, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(progress = { ((now - it.start).toFloat() / (it.stop - it.start)).coerceIn(0f, 1f) },
                modifier = Modifier.width(220.dp).height(3.dp), color = Accent, trackColor = Color(0x55FFFFFF))
        }
        if (next) nx?.let { Text("Después, ${t(it.start)}  ${it.title}", color = Color(0xFFAAAAAA), fontSize = size * 0.88f, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
