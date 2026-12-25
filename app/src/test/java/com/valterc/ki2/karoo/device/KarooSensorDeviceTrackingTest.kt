package com.valterc.ki2.karoo.device

import com.valterc.ki2.data.device.DeviceId
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KarooSensorDeviceTrackingTest {

    @Test
    fun connectThenDisconnect_clearsTrackingEntry() {
        val tracking = KarooSensorDeviceTracking()
        val deviceId = DeviceId(1001, 1, 5)

        assertFalse(tracking.isDeviceConnected(deviceId))
        tracking.deviceConnect(deviceId)
        assertTrue(tracking.isDeviceConnected(deviceId))

        tracking.deviceDisconnect(deviceId)
        assertFalse(tracking.isDeviceConnected(deviceId))
    }

    @Test
    fun disconnectUnknownDevice_doesNotAffectOtherConnectedDevices() {
        val tracking = KarooSensorDeviceTracking()
        val connected = DeviceId(1001, 1, 5)
        val unknown = DeviceId(2002, 1, 5)

        tracking.deviceConnect(connected)
        tracking.deviceDisconnect(unknown)

        assertTrue(tracking.isDeviceConnected(connected))
        assertFalse(tracking.isDeviceConnected(unknown))
    }
}
