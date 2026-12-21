package com.carpio.tv

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import com.carpio.tv.ui.AppRoot
import com.carpio.tv.ui.CarpioTheme

class MainActivity : ComponentActivity() {
    /** true mientras hay un canal reproduciéndose (para entrar en PiP al salir). */
    var playing = false
        set(v) {
            if (field == v) return
            field = v
            // Android 12+: entra en PiP solo al salir (gesto inicio, botón inicio, recientes)
            if (Build.VERSION.SDK_INT >= 31) runCatching { setPictureInPictureParams(pipParams()) }
        }
    val inPip = mutableStateOf(false)
    /** Lo pone la pantalla de canales: para la reproducción. */
    var stopPlayback: (() -> Unit)? = null
    /** Al volver a la app (en la tele sigue el canal que se estaba viendo). */
    var resumePlayback: (() -> Unit)? = null

    private fun pipParams() = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).apply {
        if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(playing)
    }.build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            // Letra del sistema muy grande: se limita a +10 % para que no se descuadre la app
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                androidx.compose.ui.unit.Density(d.density, d.fontScale.coerceAtMost(1.1f))) {
                CarpioTheme { AppRoot(this) }
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playing && Build.VERSION.SDK_INT < 31) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
        // Ventana flotante cerrada (X o arrastrada fuera): cerrar la app
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) closeApp()
    }

    override fun onStart() { super.onStart(); resumePlayback?.invoke() }

    private fun closeApp() { stopPlayback?.invoke(); finishAndRemoveTask() }

    /** Si la app queda en segundo plano sin ventana flotante (o se cierra la flotante), se para el canal. */
    override fun onStop() {
        super.onStop()
        if (isInPictureInPictureMode) closeApp() else stopPlayback?.invoke()
    }
}
