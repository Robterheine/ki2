package com.valterc.ki2.karoo.device

import com.valterc.ki2.data.device.DeviceId
import java.util.concurrent.ConcurrentHashMap

class KarooSensorDeviceTracking {

    private val deviceMap = ConcurrentHashMap<DeviceId, Boolean>()

    fun deviceConnect(uid: DeviceId) {
        deviceMap[uid] = true
    }

    fun deviceDisconnect(uid: DeviceId) {
        deviceMap.remove(uid)
    }

    fun isDeviceConnected(uid: DeviceId): Boolean {
        return deviceMap[uid] == true
    }

}
