package com.artify.multiplatform

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    Window(
        title = "Aaravune",
        state = rememberWindowState(width = 430.dp, height = 780.dp),
        onCloseRequest = ::exitApplication,
    ) {
        ArtifyApp()
    }
}
