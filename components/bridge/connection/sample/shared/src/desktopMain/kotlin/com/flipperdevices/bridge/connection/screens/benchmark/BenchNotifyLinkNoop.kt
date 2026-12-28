package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.core.di.AppGraph
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

@ContributesBinding(AppGraph::class, binding<BenchNotifyLink>())
class BenchNotifyLinkNoop @Inject constructor() : BenchNotifyLink {
    override val isSupported = false

    override suspend fun <T> withConnection(
        flipperName: String?,
        priority: FSerialLinkPriority?,
        onStatus: (String) -> Unit,
        block: suspend (BenchTransport) -> T
    ): T = error("Notify link is not supported on this platform")
}
