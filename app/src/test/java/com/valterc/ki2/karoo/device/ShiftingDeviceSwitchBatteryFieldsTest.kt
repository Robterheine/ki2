package com.valterc.ki2.karoo.device

import com.valterc.ki2.data.switches.SwitchSide
import com.valterc.ki2.data.switches.SwitchType
import com.valterc.ki2.data.switches.WirelessSwitchBatteryLevel
import com.valterc.ki2.data.switches.WirelessSwitchInfo
import com.valterc.ki2.data.switches.WirelessSwitchesInfo
import com.valterc.ki2.karoo.datatypes.Ki2DataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShiftingDeviceSwitchBatteryFieldsTest {

    @Test
    fun `null wireless switches info adds no switch battery fields`() {
        val fields = mutableMapOf<String, Double>()
        ShiftingDevice.addSwitchBatteryFields(fields, null)
        assertTrue(fields.isEmpty())
    }

    @Test
    fun `empty or unknown wireless switches omit all switch battery fields`() {
        val emptyFields = mutableMapOf<String, Double>()
        ShiftingDevice.addSwitchBatteryFields(emptyFields, WirelessSwitchesInfo(emptyList()))
        assertTrue(emptyFields.isEmpty())

        val unknownFields = mutableMapOf<String, Double>()
        ShiftingDevice.addSwitchBatteryFields(
            unknownFields,
            WirelessSwitchesInfo(
                listOf(
                    WirelessSwitchInfo(1, SwitchType.ROAD_SHIFTER, SwitchSide.LEFT, WirelessSwitchBatteryLevel.UNKNOWN),
                    WirelessSwitchInfo(2, SwitchType.ROAD_SHIFTER, SwitchSide.RIGHT, WirelessSwitchBatteryLevel.UNKNOWN)
                )
            )
        )
        assertTrue(unknownFields.isEmpty())
    }

    @Test
    fun `known left and right shifters emit left right and overall switch battery fields`() {
        val fields = mutableMapOf<String, Double>()
        ShiftingDevice.addSwitchBatteryFields(
            fields,
            WirelessSwitchesInfo(
                listOf(
                    WirelessSwitchInfo(1, SwitchType.ROAD_SHIFTER, SwitchSide.LEFT, WirelessSwitchBatteryLevel.HIGH),
                    WirelessSwitchInfo(2, SwitchType.ROAD_SHIFTER, SwitchSide.RIGHT, WirelessSwitchBatteryLevel.MID)
                )
            )
        )

        assertEquals(WirelessSwitchBatteryLevel.MID.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY])
        assertEquals(WirelessSwitchBatteryLevel.HIGH.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY_LEFT])
        assertEquals(WirelessSwitchBatteryLevel.MID.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY_RIGHT])
    }

    @Test
    fun `unknown right switch omits right field while keeping known left and overall fields`() {
        val fields = mutableMapOf<String, Double>()
        ShiftingDevice.addSwitchBatteryFields(
            fields,
            WirelessSwitchesInfo(
                listOf(
                    WirelessSwitchInfo(1, SwitchType.ROAD_SHIFTER, SwitchSide.LEFT, WirelessSwitchBatteryLevel.LOW),
                    WirelessSwitchInfo(2, SwitchType.ROAD_SHIFTER, SwitchSide.RIGHT, WirelessSwitchBatteryLevel.UNKNOWN)
                )
            )
        )

        assertEquals(WirelessSwitchBatteryLevel.LOW.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY])
        assertEquals(WirelessSwitchBatteryLevel.LOW.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY_LEFT])
        assertFalse(fields.containsKey(Ki2DataType.Field.DI2_SWITCH_BATTERY_RIGHT))
    }

    @Test
    fun `non sided switch emits overall switch battery while omitting left and right fields`() {
        val fields = mutableMapOf<String, Double>()
        ShiftingDevice.addSwitchBatteryFields(
            fields,
            WirelessSwitchesInfo(
                listOf(
                    WirelessSwitchInfo(1, SwitchType.MTB_SWITCH, SwitchSide.NONE, WirelessSwitchBatteryLevel.HIGH)
                )
            )
        )

        assertEquals(WirelessSwitchBatteryLevel.HIGH.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY])
        assertFalse(fields.containsKey(Ki2DataType.Field.DI2_SWITCH_BATTERY_LEFT))
        assertFalse(fields.containsKey(Ki2DataType.Field.DI2_SWITCH_BATTERY_RIGHT))
    }

    @Test
    fun `multiple switches on same side emit lowest known level for that side`() {
        val fields = mutableMapOf<String, Double>()
        ShiftingDevice.addSwitchBatteryFields(
            fields,
            WirelessSwitchesInfo(
                listOf(
                    WirelessSwitchInfo(1, SwitchType.ROAD_SHIFTER, SwitchSide.LEFT, WirelessSwitchBatteryLevel.HIGH),
                    WirelessSwitchInfo(2, SwitchType.TT_SWITCH, SwitchSide.LEFT, WirelessSwitchBatteryLevel.LOW),
                    WirelessSwitchInfo(3, SwitchType.ROAD_SHIFTER, SwitchSide.RIGHT, WirelessSwitchBatteryLevel.MID),
                    WirelessSwitchInfo(4, SwitchType.TT_SWITCH, SwitchSide.RIGHT, WirelessSwitchBatteryLevel.HIGH)
                )
            )
        )

        assertEquals(WirelessSwitchBatteryLevel.LOW.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY])
        assertEquals(WirelessSwitchBatteryLevel.LOW.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY_LEFT])
        assertEquals(WirelessSwitchBatteryLevel.MID.value.toDouble(), fields[Ki2DataType.Field.DI2_SWITCH_BATTERY_RIGHT])
    }
}
