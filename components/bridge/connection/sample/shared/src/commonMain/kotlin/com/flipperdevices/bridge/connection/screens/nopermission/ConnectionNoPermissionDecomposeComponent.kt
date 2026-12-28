package com.flipperdevices.bridge.connection.screens.nopermission

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.essenty.lifecycle.doOnResume
import com.flipperdevices.bridge.connection.screens.utils.PermissionChecker
import com.flipperdevices.ui.decompose.ScreenDecomposeComponent
import flipperapp.components.bridge.connection.sample.shared.generated.resources.Res
import flipperapp.components.bridge.connection.sample.shared.generated.resources.connection_test_permission_allow
import flipperapp.components.bridge.connection.sample.shared.generated.resources.connection_test_permission_settings
import flipperapp.components.bridge.connection.sample.shared.generated.resources.connection_test_require_permission
import org.jetbrains.compose.resources.stringResource

class ConnectionNoPermissionDecomposeComponent(
    componentContext: ComponentContext,
    private val permissionChecker: PermissionChecker,
    private val onGranted: () -> Unit
) : ScreenDecomposeComponent(componentContext) {
    init {
        // Called after both the permission dialog and the settings
        lifecycle.doOnResume {
            if (permissionChecker.isPermissionGranted()) onGranted()
        }
    }

    @Composable
    override fun Render() {
        val requestPermission = permissionChecker.rememberPermissionRequest()
        var isRequested by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!isRequested) {
                isRequested = true
                requestPermission()
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
        ) {
            Text(text = stringResource(Res.string.connection_test_require_permission))
            Button(onClick = requestPermission) {
                Text(text = stringResource(Res.string.connection_test_permission_allow))
            }
            OutlinedButton(onClick = permissionChecker::openSettings) {
                Text(text = stringResource(Res.string.connection_test_permission_settings))
            }
        }
    }
}
