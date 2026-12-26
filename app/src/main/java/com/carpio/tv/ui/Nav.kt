package com.carpio.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                        val r = runCatching { com.carpio.tv.data.importLists(app.db, body) }.getOrDefault(com.carpio.tv.data.ListsCount(0, 0, 0))
                        android.widget.Toast.makeText(ctx, "Listas nuevas recibidas: ${r.lists}${r.extras}", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            runCatching { srv.start() }
            onDispose { srv.stop() }
        }
    }
    val go: (Screen) -> Unit = { screen = it }
    if (screen != Screen.Lists) BackHandler { screen = Screen.Lists }
    // Arranque: logo animado ~1 s
    var splash by rememberSaveable { mutableStateOf(true) }
    if (splash) { Splash { splash = false }; return }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      // Paso suave entre pantallas: fundido y un leve deslizamiento
      androidx.compose.animation.AnimatedContent(screen, label = "nav", transitionSpec = {
          (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) +
              androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(260)) { it / 14 }) togetherWith
              androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160))
      }) { s ->
        when (s) {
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
}

@Composable
private fun Splash(done: () -> Unit) {
    val scale = remember { androidx.compose.animation.core.Animatable(0.6f) }
    val alpha = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, androidx.compose.animation.core.tween(450)) }
        scale.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 300f))
        kotlinx.coroutines.delay(450)
        alpha.animateTo(0f, androidx.compose.animation.core.tween(220))
        done()
    }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black),
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        Column(Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value; this.alpha = alpha.value },
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.carpio.tv.R.drawable.logo), null,
                Modifier.size(110.dp).shadow(40.dp, androidx.compose.foundation.shape.RoundedCornerShape(26.dp), spotColor = Accent))
            Text("CARPIOTV", Modifier.padding(top = 16.dp), color = androidx.compose.ui.graphics.Color.White,
                fontSize = 20.sp, letterSpacing = 4.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold)
        }
    }
}
