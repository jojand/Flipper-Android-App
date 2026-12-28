package com.flipperdevices.toolstab.impl.api

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.pushToFront
import com.flipperdevices.core.ui.lifecycle.viewModelWithFactory
import com.flipperdevices.metric.api.MetricApi
import com.flipperdevices.metric.api.events.SimpleEvent
import com.flipperdevices.toolstab.impl.composable.ComposableHub
import com.flipperdevices.toolstab.impl.model.ToolsNavigationConfig
import com.flipperdevices.toolstab.impl.viewmodel.ToolsExperimentalViewModel
import com.flipperdevices.toolstab.impl.viewmodel.ToolsNotificationViewModel
import com.flipperdevices.ui.decompose.ScreenDecomposeComponent
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.Provider

class ToolsMainScreenDecomposeComponentImpl @AssistedInject constructor(
    @Assisted componentContext: ComponentContext,
    @Assisted private val navigation: StackNavigation<ToolsNavigationConfig>,
    private val toolsNotificationViewModelProvider: Provider<ToolsNotificationViewModel>,
    private val experimentalViewModelProvider: Provider<ToolsExperimentalViewModel>,
    private val metricApi: MetricApi
) : ScreenDecomposeComponent(componentContext) {
    @Composable
    @Suppress("NonSkippableComposable")
    override fun Render() {
        val nfcAttackViewModel = viewModelWithFactory(key = null) {
            toolsNotificationViewModelProvider.invoke()
        }
        val hasNotification by nfcAttackViewModel.hasNotificationStateFlow.collectAsState()

        val experimentalViewModel = viewModelWithFactory(key = null) {
            experimentalViewModelProvider.invoke()
        }
        val isExperimentalEnabled by experimentalViewModel.isEnabledStateFlow.collectAsState()

        ComposableHub(
            hasNotification = hasNotification,
            isSubGhzStreamVisible = isExperimentalEnabled,
            onOpenMfKey32 = {
                navigation.pushToFront(ToolsNavigationConfig.MfKey32)
            },
            onOpenRemoteControls = {
                metricApi.reportSimpleEvent(SimpleEvent.OPEN_INFRARED_LIBRARY)
                navigation.pushToFront(ToolsNavigationConfig.RemoteControls)
            },
            onOpenSubGhzStream = {
                navigation.pushToFront(ToolsNavigationConfig.SubGhzStream)
            }
        )
    }

    @AssistedFactory
    fun interface Factory {
        operator fun invoke(
            componentContext: ComponentContext,
            navigation: StackNavigation<ToolsNavigationConfig>
        ): ToolsMainScreenDecomposeComponentImpl
    }
}
