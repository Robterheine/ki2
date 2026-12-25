package com.valterc.ki2.data.switches

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class WirelessSwitchesInfoTest {

    @Test
    fun `lowest known level is independent of switch order`() {
        val knownLevels = listOf(
            WirelessSwitchBatteryLevel.LOW,
            WirelessSwitchBatteryLevel.MID,
            WirelessSwitchBatteryLevel.HIGH
        )
        for ((firstIndex, first) in knownLevels.withIndex()) {
            for ((secondIndex, second) in knownLevels.withIndex()) {
                assertEquals(
                    knownLevels[minOf(firstIndex, secondIndex)],
                    switches(first, second).lowestBatteryLevel
                )
            }
        }
    }

    @ParameterizedTest
    @EnumSource(WirelessSwitchBatteryLevel::class)
    fun `single switch reports its level`(level: WirelessSwitchBatteryLevel) {
        assertEquals(level, switches(level).lowestBatteryLevel)
    }

    @ParameterizedTest
    @EnumSource(WirelessSwitchBatteryLevel::class)
    fun `unknown levels do not mask known levels`(level: WirelessSwitchBatteryLevel) {
        assertEquals(
            level,
            switches(WirelessSwitchBatteryLevel.UNKNOWN, level, WirelessSwitchBatteryLevel.UNKNOWN).lowestBatteryLevel
        )
    }

    @Test
    fun `all received switches participate in the minimum`() {
        assertEquals(
            WirelessSwitchBatteryLevel.LOW,
            switches(
                WirelessSwitchBatteryLevel.HIGH,
                WirelessSwitchBatteryLevel.MID,
                WirelessSwitchBatteryLevel.UNKNOWN,
                WirelessSwitchBatteryLevel.LOW
            ).lowestBatteryLevel
        )
    }

    @Test
    fun `no switches reports unknown`() {
        assertEquals(WirelessSwitchBatteryLevel.UNKNOWN, switches().lowestBatteryLevel)
    }

    @Test
    fun `unpaired and unknown switch types do not affect the minimum`() {
        val info = WirelessSwitchesInfo(
            listOf(
                WirelessSwitchInfo(1, SwitchType.ROAD_SHIFTER, SwitchSide.LEFT, WirelessSwitchBatteryLevel.HIGH),
                WirelessSwitchInfo(2, SwitchType.NONE, SwitchSide.NONE, WirelessSwitchBatteryLevel.LOW),
                WirelessSwitchInfo(3, SwitchType.UNKNOWN, SwitchSide.NONE, WirelessSwitchBatteryLevel.LOW)
            )
        )
        assertEquals(WirelessSwitchBatteryLevel.HIGH, info.lowestBatteryLevel)
    }

    @Test
    fun `side specific lowest level filters by left and right independently`() {
        val info = WirelessSwitchesInfo(
            listOf(
                WirelessSwitchInfo(1, SwitchType.ROAD_SHIFTER, SwitchSide.LEFT, WirelessSwitchBatteryLevel.HIGH),
                WirelessSwitchInfo(2, SwitchType.ROAD_SHIFTER, SwitchSide.RIGHT, WirelessSwitchBatteryLevel.LOW),
                WirelessSwitchInfo(3, SwitchType.TT_SWITCH, SwitchSide.NONE, WirelessSwitchBatteryLevel.MID),
                WirelessSwitchInfo(4, SwitchType.SWITCH, SwitchSide.LEFT_OR_RIGHT, WirelessSwitchBatteryLevel.LOW)
            )
        )

        assertEquals(WirelessSwitchBatteryLevel.HIGH, info.getLowestBatteryLevel(SwitchSide.LEFT))
        assertEquals(WirelessSwitchBatteryLevel.LOW, info.getLowestBatteryLevel(SwitchSide.RIGHT))
    }

    @Test
    fun `multiple switches on same side return lowest known level`() {
        val info = WirelessSwitchesInfo(
            listOf(
                WirelessSwitchInfo(1, SwitchType.ROAD_SHIFTER, SwitchSide.LEFT, WirelessSwitchBatteryLevel.HIGH),
                WirelessSwitchInfo(2, SwitchType.TT_SWITCH, SwitchSide.LEFT, WirelessSwitchBatteryLevel.UNKNOWN),
                WirelessSwitchInfo(3, SwitchType.SWITCH, SwitchSide.LEFT, WirelessSwitchBatteryLevel.MID),
                WirelessSwitchInfo(4, SwitchType.ROAD_SHIFTER, SwitchSide.RIGHT, WirelessSwitchBatteryLevel.UNKNOWN)
            )
        )

        assertEquals(WirelessSwitchBatteryLevel.MID, info.getLowestBatteryLevel(SwitchSide.LEFT))
        assertEquals(WirelessSwitchBatteryLevel.UNKNOWN, info.getLowestBatteryLevel(SwitchSide.RIGHT))
    }

    private fun switches(vararg levels: WirelessSwitchBatteryLevel) = WirelessSwitchesInfo(
        levels.mapIndexed { index, level ->
            WirelessSwitchInfo(index + 1, SwitchType.ROAD_SHIFTER, SwitchSide.NONE, level)
        }
    )
}
