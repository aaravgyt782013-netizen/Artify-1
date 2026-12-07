package com.artify.multiplatform

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.artify.multiplatform.data.ArtifyApi
import com.artify.multiplatform.data.Session
import com.artify.multiplatform.theme.ArtifyTheme
import com.artify.multiplatform.ui.HomeScreen
import com.artify.multiplatform.ui.LoginScreen
import kotlinx.coroutines.launch

sealed interface ScreenState {
    data object Loading : ScreenState
    data class Login(val error: String? = null, val busy: Boolean = false) : ScreenState
    data class Home(val session: Session) : ScreenState
}

@Composable
fun ArtifyApp() {
    val api = remember { ArtifyApi() }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ScreenState>(ScreenState.Loading) }

    LaunchedEffect(Unit) {
        val saved = api.tokenStore.load()
        if (saved != null) {
            val me = runCatching { api.me(saved) }.getOrNull()
            state = if (me != null) {
                ScreenState.Home(Session(saved, me))
            } else {
                api.tokenStore.clear()
                ScreenState.Login()
            }
        } else {
            state = ScreenState.Login()
        }
    }

    ArtifyTheme {
        when (val s = state) {
            is ScreenState.Loading -> {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(34.dp))
                }
            }
            is ScreenState.Login -> {
                LoginScreen(
                    error = s.error,
                    busy = s.busy,
                    onLogin = { email, password ->
                        scope.launch {
                            state = ScreenState.Login(busy = true)
                            runCatching { api.login(email, password) }
                                .onSuccess { session ->
                                    api.tokenStore.save(session.token)
                                    state = ScreenState.Home(session)
                                }
                                .onFailure {
                                    state = ScreenState.Login(error = it.message ?: "Sign-in failed.")
                                }
                        }
                    },
                )
            }
            is ScreenState.Home -> {
                HomeScreen(
                    api = api,
                    session = s.session,
                    onLogout = {
                        api.tokenStore.clear()
                        state = ScreenState.Login()
                    },
                )
            }
        }
    }
}
