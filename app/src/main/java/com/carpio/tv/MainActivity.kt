package com.carpio.tv

import android.app.PictureInPictureParams
import android.content.res.Configuration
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
    val inPip = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CarpioTheme { AppRoot(this) } }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (playing) enterPictureInPictureMode(
            PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
        )
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
    }
}
