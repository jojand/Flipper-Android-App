package com.flipperdevices.subghzstream.impl.session

fun interface StreamPermissionChecker {
    /**
     * @return true if application is allowed to search for Bluetooth devices and connect to them
     */
    fun isGranted(): Boolean
}
