package com.flipperdevices.subghzstream.impl.api

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import com.arkivanov.decompose.ComponentContext
import com.flipperdevices.core.di.AppGraph
import com.flipperdevices.core.ui.lifecycle.viewModelWithFactory
import com.flipperdevices.core.ui.lifecycle.viewModelWithFactoryWithoutRemember
import com.flipperdevices.subghzstream.api.SubGhzStreamDecomposeComponent
import com.flipperdevices.subghzstream.impl.composable.ComposableSubGhzStream
import com.flipperdevices.subghzstream.impl.session.isRunning
import com.flipperdevices.subghzstream.impl.viewmodel.SubGhzStreamViewModel
import com.flipperdevices.ui.decompose.DecomposeOnBackParameter
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.Provider
import uk.kulikov.metro.assisted.ContributesAssistedFactory

@ContributesAssistedFactory(AppGraph::class, SubGhzStreamDecomposeComponent.Factory::class)
class SubGhzStreamDecomposeComponentImpl @AssistedInject constructor(
    @Assisted componentContext: ComponentContext,
    @Assisted private val onBack: DecomposeOnBackParameter,
    private val viewModelProvider: Provider<SubGhzStreamViewModel>
) : SubGhzStreamDecomposeComponent(componentContext) {
    /**
     * Called when another tab is opened or the application goes to the background,
     * a closed screen is handled by the view model
     */
    override fun onStop() {
        super.onStop()
        viewModelWithFactoryWithoutRemember(key = null) { viewModelProvider.invoke() }.stop()
    }

    @Composable
    @Suppress("NonSkippableComposable")
    override fun Render() {
        val viewModel = viewModelWithFactory(key = null) { viewModelProvider.invoke() }
        val state by viewModel.getState().collectAsState()

        KeepScreenOn(isEnabled = state.stream.isRunning())
        ComposableSubGhzStream(
            state = state,
            onBack = onBack::invoke,
            onStart = viewModel::start,
            onStop = viewModel::stop
        )
    }
}

@Composable
private fun KeepScreenOn(isEnabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, isEnabled) {
        view.keepScreenOn = isEnabled
        onDispose { view.keepScreenOn = false }
    }
}
