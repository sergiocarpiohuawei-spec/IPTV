package com.carpio.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.carpio.tv.App
import com.carpio.tv.MainActivity
import kotlinx.coroutines.launch

/** Último comando /play recibido (JSON) o "stop"; lo consume la pantalla de receptor. */
val incoming = mutableStateOf<String?>(null)

sealed class Screen {
    object Lists : Screen()
    data class Edit(val id: Long?) : Screen()
    data class Home(val id: Long) : Screen()
    data class Browse(val id: Long) : Screen()
    data class Vod(val id: Long, val kind: String) : Screen()
    data class Account(val id: Long) : Screen()
    data class Downloads(val from: Long?) : Screen()
    object Settings : Screen()
    object Receiver : Screen()
}

@Composable
fun AppRoot(act: MainActivity) {
    val app = act.application as App
    val isTv = app.isTv
    var screen by remember { mutableStateOf<Screen>(Screen.Lists) }
    if (isTv) {
        val scope = rememberCoroutineScope()
        val ctx = androidx.compose.ui.platform.LocalContext.current
        DisposableEffect(Unit) {
            val srv = com.carpio.tv.data.ReceiverServer(act) { cmd, body ->
                when (cmd) {
                    "play" -> { incoming.value = body; screen = Screen.Receiver }
                    "stop" -> incoming.value = "stop"
                    "lists" -> scope.launch {
                        val n = runCatching { com.carpio.tv.data.importLists(app.db, body) }.getOrDefault(0)
                        android.widget.Toast.makeText(ctx, "Recibidas $n listas nuevas", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            runCatching { srv.start() }
            onDispose { srv.stop() }
        }
    }
    val go: (Screen) -> Unit = { screen = it }
    if (screen != Screen.Lists) BackHandler { screen = Screen.Lists }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val s = screen) {
            Screen.Lists -> ListsScreen(app, go)
            is Screen.Edit -> EditScreen(app, s.id) { go(Screen.Lists) }
            is Screen.Home -> HomeScreen(app, s.id, go) { go(Screen.Lists) }
            is Screen.Browse -> BrowseScreen(act, app, s.id) { go(Screen.Home(s.id)) }
            is Screen.Vod -> VodScreen(act, app, s.id, s.kind) { go(Screen.Home(s.id)) }
            is Screen.Account -> AccountScreen(app, s.id) { go(Screen.Lists) }
            is Screen.Downloads -> DownloadsScreen(act, app) { go(s.from?.let { Screen.Home(it) } ?: Screen.Lists) }
            Screen.Settings -> SettingsScreen(app) { go(Screen.Lists) }
            Screen.Receiver -> ReceiverScreen(act, app) { go(Screen.Lists) }
        }
    }
}
