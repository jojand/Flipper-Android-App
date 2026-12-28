package com.flipperdevices.bridge.connection.screens.utils

import androidx.compose.runtime.Composable

interface PermissionChecker {
    fun isPermissionGranted(): Boolean

    /**
     * @return action which shows the system permission dialog.
     * System ignores it silently when user has denied permissions several times,
     * so [openSettings] should be available too
     */
    @Composable
    fun rememberPermissionRequest(): () -> Unit

    fun openSettings()
}
