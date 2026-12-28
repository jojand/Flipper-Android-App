package com.flipperdevices.subghzstream.impl.session

import android.content.Context
import com.flipperdevices.bridge.api.utils.PermissionHelper
import com.flipperdevices.core.di.AppGraph
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

@ContributesBinding(AppGraph::class, binding<StreamPermissionChecker>())
class StreamPermissionCheckerImpl @Inject constructor(
    private val context: Context
) : StreamPermissionChecker {
    override fun isGranted(): Boolean =
        PermissionHelper.getUngrantedPermission(context, PermissionHelper.getRequiredPermissions()).isEmpty()
}
