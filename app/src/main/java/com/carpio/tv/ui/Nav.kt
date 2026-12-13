package com.carpio.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.carpio.tv.App
import com.carpio.tv.MainActivity

sealed class Screen {
    object Lists : Screen()
    data class Edit(val id: Long?) : Screen()
    data class Browse(val id: Long) : Screen()
    data class Account(val id: Long) : Screen()
    object Settings : Screen()
    object Receiver : Screen()
}

@Composable
fun AppRoot(act: MainActivity) {
    val app = act.application as App
    val isTv = remember {
        (act.getSystemService(android.app.UiModeManager::class.java).currentModeType ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) ||
            act.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    }
    var screen by remember { mutableStateOf<Screen>(if (isTv) Screen.Receiver else Screen.Lists) }
    val go: (Screen) -> Unit = { screen = it }
    if (screen == Screen.Lists && isTv) BackHandler { screen = Screen.Receiver }
    else if (screen != Screen.Lists && screen != Screen.Receiver) BackHandler { screen = Screen.Lists }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val s = screen) {
            Screen.Lists -> ListsScreen(app, go)
            is Screen.Edit -> EditScreen(app, s.id) { go(Screen.Lists) }
            is Screen.Browse -> BrowseScreen(act, app, s.id) { go(Screen.Lists) }
            is Screen.Account -> AccountScreen(app, s.id) { go(Screen.Lists) }
            Screen.Settings -> SettingsScreen(app) { go(Screen.Lists) }
            Screen.Receiver -> ReceiverScreen(act, app) { go(Screen.Lists) }
        }
    }
}
