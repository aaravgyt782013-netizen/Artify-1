package com.artify.multiplatform

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** Entry point the iOS app (Xcode) calls to mount the Compose UI. */
fun MainViewController(): UIViewController = ComposeUIViewController { ArtifyApp() }
