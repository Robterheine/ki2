package com.valterc.ki2.services;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.valterc.ki2.data.lights.BikeLightCommand;
import com.valterc.ki2.data.lights.BikeLightInfo;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

class BikeLightGroupCommandTest {

    @Test
    void toggleWithFrontOnAndRearOff_turnsAllOff() {
        BikeLightInfo frontOn = new BikeLightInfo(BikeLightInfo.LIGHT_TYPE_HEADLIGHT, false, 2, 1, true);
        BikeLightInfo rearOff = new BikeLightInfo(BikeLightInfo.LIGHT_TYPE_TAILLIGHT, true, 1, 0, true);

        BikeLightCommand effective = Ki2Service.resolveGroupBikeLightCommand(
                BikeLightCommand.TOGGLE,
                Arrays.asList(frontOn, rearOff));

        assertEquals(BikeLightCommand.OFF, effective);
    }

    @Test
    void toggleWithBothOff_turnsAllOn() {
        BikeLightInfo frontOff = new BikeLightInfo(BikeLightInfo.LIGHT_TYPE_HEADLIGHT, false, 1, 0, true);
        BikeLightInfo rearOff = new BikeLightInfo(BikeLightInfo.LIGHT_TYPE_TAILLIGHT, true, 1, 0, true);

        BikeLightCommand effective = Ki2Service.resolveGroupBikeLightCommand(
                BikeLightCommand.TOGGLE,
                Arrays.asList(frontOff, rearOff));

        assertEquals(BikeLightCommand.TURN_ON, effective);
    }

    @Test
    void toggleWithBothOn_turnsAllOff() {
        BikeLightInfo frontOn = new BikeLightInfo(BikeLightInfo.LIGHT_TYPE_HEADLIGHT, false, 2, 1, true);
        BikeLightInfo rearOn = new BikeLightInfo(BikeLightInfo.LIGHT_TYPE_TAILLIGHT, true, 2, 7, true);

        BikeLightCommand effective = Ki2Service.resolveGroupBikeLightCommand(
                BikeLightCommand.TOGGLE,
                Arrays.asList(frontOn, rearOn));

        assertEquals(BikeLightCommand.OFF, effective);
    }

    @Test
    void toggleWithEmptyInfoList_preservesToggle() {
        assertEquals(
                BikeLightCommand.TOGGLE,
                Ki2Service.resolveGroupBikeLightCommand(BikeLightCommand.TOGGLE, Collections.emptyList()));
        assertEquals(
                BikeLightCommand.TOGGLE,
                Ki2Service.resolveGroupBikeLightCommand(BikeLightCommand.TOGGLE, null));
    }

    @Test
    void explicitNonToggleCommands_passThroughUnchanged() {
        BikeLightInfo frontOn = new BikeLightInfo(BikeLightInfo.LIGHT_TYPE_HEADLIGHT, false, 2, 1, true);

        assertEquals(BikeLightCommand.STEADY_HIGH,
                Ki2Service.resolveGroupBikeLightCommand(BikeLightCommand.STEADY_HIGH, Collections.singletonList(frontOn)));
        assertEquals(BikeLightCommand.FLASH,
                Ki2Service.resolveGroupBikeLightCommand(BikeLightCommand.FLASH, Collections.singletonList(frontOn)));
        assertEquals(BikeLightCommand.OFF,
                Ki2Service.resolveGroupBikeLightCommand(BikeLightCommand.OFF, Collections.singletonList(frontOn)));
        assertEquals(BikeLightCommand.CYCLE_MODE,
                Ki2Service.resolveGroupBikeLightCommand(BikeLightCommand.CYCLE_MODE, Collections.singletonList(frontOn)));
        assertEquals(BikeLightCommand.TURN_ON,
                Ki2Service.resolveGroupBikeLightCommand(BikeLightCommand.TURN_ON, Collections.singletonList(frontOn)));
    }
}
