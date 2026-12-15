package com.carpio.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carpio.tv.R

/** Logo + "CarpioTV" (con el nombre opcional). */
@Composable
fun AppBrand(showName: Boolean = true, onClick: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)
        .let { if (onClick != null) it.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick) else it }) {
        Image(painterResource(R.drawable.logo), "CarpioTV",
            Modifier.size(32.dp).clip(RoundedCornerShape(7.dp)))
        if (showName) Row {
            Text(" Carpio", fontWeight = FontWeight.Bold, color = Color.White)
            Text("TV", fontWeight = FontWeight.Bold, color = Accent)
        }
    }
}

/** Línea divisoria en el borde superior (separa la barra de la app del contenido). */
fun Modifier.topDivider(): Modifier = this.drawBehind {
    drawLine(Accent, androidx.compose.ui.geometry.Offset(0f, 0f),
        androidx.compose.ui.geometry.Offset(size.width, 0f), strokeWidth = 3.dp.toPx())
}
