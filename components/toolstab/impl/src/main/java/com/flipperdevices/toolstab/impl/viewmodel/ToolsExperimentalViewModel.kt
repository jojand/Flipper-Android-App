package com.flipperdevices.toolstab.impl.viewmodel

import androidx.datastore.core.DataStore
import com.flipperdevices.core.preference.pb.Settings
import com.flipperdevices.core.ui.lifecycle.DecomposeViewModel
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class ToolsExperimentalViewModel @Inject constructor(
    settings: DataStore<Settings>
) : DecomposeViewModel() {
    val isEnabledStateFlow: StateFlow<Boolean> = settings.data
        .map { it.enabled_experimental_functions }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
}
