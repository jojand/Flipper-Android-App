package com.flipperdevices.toolstab.impl.model

import com.flipperdevices.deeplink.model.Deeplink
import kotlinx.serialization.Serializable

@Serializable
sealed class ToolsNavigationConfig {
    @Serializable
    data object Main : ToolsNavigationConfig()

    @Serializable
    data object MfKey32 : ToolsNavigationConfig()

    @Serializable
    data object RemoteControls : ToolsNavigationConfig()

    @Serializable
    data object SubGhzStream : ToolsNavigationConfig()
}

fun Deeplink.BottomBar.ToolsTab?.toConfigStack(): List<ToolsNavigationConfig> {
    val stack = mutableListOf<ToolsNavigationConfig>(ToolsNavigationConfig.Main)
    when (this) {
        is Deeplink.BottomBar.ToolsTab.OpenMfKey -> stack.add(ToolsNavigationConfig.MfKey32)
        null -> {}
    }
    return stack
}
