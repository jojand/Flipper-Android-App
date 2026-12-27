package com.flipperdevices.bridge.connection.feature.serialspeed.api

import com.flipperdevices.bridge.connection.feature.common.api.FDeviceFeatureApi
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkApi
import com.flipperdevices.bridge.connection.transport.common.api.serial.FlipperSerialSpeed
import kotlinx.coroutines.flow.StateFlow

interface FSpeedFeatureApi : FDeviceFeatureApi {
    suspend fun getSpeed(): StateFlow<FlipperSerialSpeed>

    /**
     * @return null if transport has no tunable link, for example USB
     */
    fun getLinkApi(): FSerialLinkApi?
}
