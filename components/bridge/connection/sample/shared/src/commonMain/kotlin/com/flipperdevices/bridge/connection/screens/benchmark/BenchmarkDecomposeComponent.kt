package com.flipperdevices.bridge.connection.screens.benchmark

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.arkivanov.decompose.ComponentContext
import com.flipperdevices.core.ui.lifecycle.viewModelWithFactoryWithoutRemember
import com.flipperdevices.ui.decompose.ScreenDecomposeComponent
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.Provider

class BenchmarkDecomposeComponent @AssistedInject constructor(
    @Assisted componentContext: ComponentContext,
    private val benchmarkViewModelProvider: Provider<BenchmarkViewModel>
) : ScreenDecomposeComponent(componentContext) {
    private val benchmarkViewModel = viewModelWithFactoryWithoutRemember(null) {
        benchmarkViewModelProvider.invoke()
    }

    @Composable
    override fun Render() {
        val state by benchmarkViewModel.getState().collectAsState()
        BenchmarkComposable(
            state = state,
            onConfigChange = benchmarkViewModel::onConfigChange,
            onInstall = benchmarkViewModel::install,
            onRun = benchmarkViewModel::runOnce,
            onRunAll = benchmarkViewModel::runAllPayloads,
            onStop = benchmarkViewModel::stop
        )
    }

    @AssistedFactory
    fun interface Factory {
        operator fun invoke(
            componentContext: ComponentContext
        ): BenchmarkDecomposeComponent
    }
}
