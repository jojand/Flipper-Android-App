package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.bridge.connection.feature.provider.api.FFeatureProvider
import com.flipperdevices.bridge.connection.feature.provider.api.getSync
import com.flipperdevices.bridge.connection.feature.rpc.api.FRpcFeatureApi
import com.flipperdevices.core.di.AppGraph
import com.flipperdevices.subghzstream.link.BenchAppInstaller
import com.flipperdevices.subghzstream.link.BenchAppRefusedException
import com.flipperdevices.subghzstream.link.startNotifyBenchApp
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

interface StreamAppLauncher {
    /**
     * Does nothing if Flipper already has the same version
     */
    suspend fun install()

    /**
     * The normal connection is lost soon after that
     *
     * @throws BenchAppRefusedException if application is not started and connection remains
     */
    suspend fun start()
}

@ContributesBinding(AppGraph::class, binding<StreamAppLauncher>())
class StreamAppLauncherImpl @Inject constructor(
    private val installer: BenchAppInstaller,
    private val featureProvider: FFeatureProvider
) : StreamAppLauncher {
    override suspend fun install() = installer.install(onStatus = {})

    override suspend fun start() {
        val rpc = checkNotNull(featureProvider.getSync<FRpcFeatureApi>()) { "Flipper is not connected" }
        rpc.startNotifyBenchApp()
    }
}
