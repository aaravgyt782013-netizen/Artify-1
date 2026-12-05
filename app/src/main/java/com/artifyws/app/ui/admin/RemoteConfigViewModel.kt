package com.artifyws.app.ui.admin

import androidx.lifecycle.ViewModel
import com.artifyws.app.data.admin.AppRemoteConfig
import com.artifyws.app.data.admin.RemoteConfigRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Read-only bridge that lets composables observe the admin-published config. */
@HiltViewModel
class RemoteConfigViewModel @Inject constructor(
    repository: RemoteConfigRepository,
) : ViewModel() {
    val config: StateFlow<AppRemoteConfig> = repository.config
}
