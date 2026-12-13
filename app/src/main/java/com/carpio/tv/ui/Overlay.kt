package com.carpio.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.carpio.tv.data.Channel

/** Panel lateral con los canales de la carpeta, encima del vídeo. */
@Composable
fun ChannelPanel(ctl: PlayerController, modifier: Modifier, onPick: (Channel) -> Unit, onClose: () -> Unit) {
    val chs = ctl.channels
    val curIdx = chs.indexOfFirst { it.id == ctl.current?.id }.coerceAtLeast(0)
    val state = rememberLazyListState(maxOf(0, curIdx - 3))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { focus.requestFocus() } }
    Column(modifier.background(Color(0xE616181E))) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Canales", Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleMedium)
            IconButton(onClose) { Icon(Icons.Default.Close, "Cerrar", tint = Color.White) }
        }
        if (chs.isEmpty()) Text("Sin canales en esta carpeta", Modifier.padding(12.dp), color = Color.Gray)
        LazyColumn(state = state) {
            itemsIndexed(chs, key = { _, c -> c.id }) { i, c ->
                val sel = c.id == ctl.current?.id
                Row(
                    Modifier.fillMaxWidth()
                        .let { if (i == curIdx) it.focusRequester(focus) else it }
                        .tvFocus().clickable { onPick(c) }
                        .background(if (sel) Accent.copy(alpha = 0.25f) else Color.Transparent)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(40.dp, 30.dp).background(Color(0xFF22252D)), contentAlignment = Alignment.Center) {
                        if (c.logo != null) AsyncImage(c.logo, null, Modifier.fillMaxSize().padding(2.dp))
                    }
                    Text(c.name, Modifier.padding(start = 10.dp), color = Color.White, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
