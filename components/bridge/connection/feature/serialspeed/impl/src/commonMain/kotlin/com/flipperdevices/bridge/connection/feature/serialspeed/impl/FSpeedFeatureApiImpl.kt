package com.flipperdevices.bridge.connection.feature.serialspeed.impl

import com.flipperdevices.bridge.connection.feature.serialspeed.api.FSpeedFeatureApi
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialDeviceApi
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkApi
import com.flipperdevices.bridge.connection.transport.common.api.serial.FlipperSerialSpeed
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.flow.StateFlow

class FSpeedFeatureApiImpl @AssistedInject constructor(
    @Assisted private val serialApi: FSerialDeviceApi,
    @Assisted private val linkApi: FSerialLinkApi?
) : FSpeedFeatureApi {
    override suspend fun getSpeed(): StateFlow<FlipperSerialSpeed> {
        return serialApi.getSpeed()
    }

    override fun getLinkApi(): FSerialLinkApi? = linkApi

    @AssistedFactory
    fun interface InternalFactory {
        operator fun invoke(
            serialApi: FSerialDeviceApi,
            linkApi: FSerialLinkApi?
        ): FSpeedFeatureApiImpl
    }
}
