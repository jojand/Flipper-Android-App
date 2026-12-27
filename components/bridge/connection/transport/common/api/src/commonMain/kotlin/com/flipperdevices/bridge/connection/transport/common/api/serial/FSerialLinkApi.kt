package com.flipperdevices.bridge.connection.transport.common.api.serial

/**
 * Control over parameters of the radio link, implemented only by transports which have them
 */
interface FSerialLinkApi {
    fun requestLinkPriority(priority: FSerialLinkPriority)
    suspend fun getLinkInfo(): FSerialLinkInfo
}

enum class FSerialLinkPriority {
    BALANCED,
    HIGH
}

/**
 * @param requestedPriority last priority requested on this connection, null if there was none
 * @param txPhy null if it can't be read
 * @param rxPhy null if it can't be read
 */
data class FSerialLinkInfo(
    val mtu: Int,
    val txPhy: String?,
    val rxPhy: String?,
    val requestedPriority: FSerialLinkPriority?
)
