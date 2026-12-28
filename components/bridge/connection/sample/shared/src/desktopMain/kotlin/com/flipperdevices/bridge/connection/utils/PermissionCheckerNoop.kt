package com.flipperdevices.bridge.connection.utils

import androidx.compose.runtime.Composable
import com.flipperdevices.bridge.connection.screens.utils.PermissionChecker
import com.flipperdevices.core.di.AppGraph
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

@ContributesBinding(AppGraph::class, binding<PermissionChecker>())
class PermissionCheckerNoop @Inject constructor() : PermissionChecker {
    override fun isPermissionGranted() = true

    @Composable
    override fun rememberPermissionRequest(): () -> Unit = {}

    override fun openSettings() = Unit
}
