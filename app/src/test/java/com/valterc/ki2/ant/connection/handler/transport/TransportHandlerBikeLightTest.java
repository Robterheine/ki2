package com.valterc.ki2.ant.connection.handler.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.os.Parcelable;

import com.dsi.ant.message.EventCode;
import com.dsi.ant.message.fromant.MessageFromAntType;
import com.dsi.ant.message.ipc.AntMessageParcel;
import com.valterc.ki2.ant.connection.IDeviceConnectionListener;
import com.valterc.ki2.data.command.CommandType;
import com.valterc.ki2.data.connection.ConnectionStatus;
import com.valterc.ki2.data.device.DeviceId;
import com.valterc.ki2.data.device.DeviceType;
import com.valterc.ki2.data.info.DataType;
import com.valterc.ki2.data.lights.BikeLightCommand;
import com.valterc.ki2.data.lights.BikeLightInfo;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

class TransportHandlerBikeLightTest {

    private static final int PAGE_LIGHT_STATES_1 = 0x01;
    private static final int PAGE_CONNECT_COMMAND = 0x21;
    private static final int PAGE_LIGHT_SETTINGS = 0x22;
    private static final int BEAM_OFF = 1;
    private static final int BEAM_NORMAL = 2;

    private static AntMessageParcel broadcastParcel(byte[] payload8) {
        byte[] content = new byte[9];
        content[0] = 0;
        System.arraycopy(payload8, 0, content, 1, 8);
        return new AntMessageParcel(MessageFromAntType.BROADCAST_DATA.getMessageId(), content);
    }

    private static AntMessageParcel eventParcel(EventCode eventCode) {
        byte[] content = new byte[]{0, 0x01, (byte) eventCode.getRawValue()};
        return new AntMessageParcel(MessageFromAntType.CHANNEL_EVENT.getMessageId(), content);
    }

    private static byte[] buildLightStatesPage(int lightIndex, int lightType, int beam, int mode, int echoedSeq) {
        byte[] payload = new byte[8];
        payload[0] = (byte) PAGE_LIGHT_STATES_1;
        payload[1] = (byte) (lightIndex & 0x3F);
        payload[2] = (byte) ((2 << 5) | ((lightType & 0x07) << 2));
        payload[4] = (byte) (echoedSeq & 0xFF);
        payload[6] = (byte) (((mode & 0x3F) << 2) | (beam & 0x03));
        return payload;
    }

    private static final class Harness implements TransportHandler.ChannelAdapter, IDeviceConnectionListener {
        private static final int ANT_BIKE_LIGHT_DEVICE_TYPE = 35;
        final DeviceId deviceId = new DeviceId(12345, ANT_BIKE_LIGHT_DEVICE_TYPE, 1);
        final AtomicLong clock = new AtomicLong(1_000L);
        final List<byte[]> sentAckPayloads = new ArrayList<>();
        final List<BikeLightInfo> emittedLightInfos = new ArrayList<>();
        final TransportHandler transportHandler;

        int throwOnNextSends = 0;

        Harness() {
            this.transportHandler = new TransportHandler(deviceId, this, this, null, clock::get);
        }

        @Override
        public void sendAcknowledgedData(byte[] payload) {
            if (throwOnNextSends > 0) {
                throwOnNextSends--;
                throw new IllegalStateException("Simulated ANT channel busy/closed");
            }
            sentAckPayloads.add(Arrays.copyOf(payload, payload.length));
        }

        @Override
        public void setBroadcastData(byte[] payload) {
        }

        @Override
        public void onConnectionStatus(DeviceId deviceId, ConnectionStatus connectionStatus) {
        }

        @Override
        public void onData(DeviceId deviceId, DataType dataType, Parcelable data) {
            if (dataType == DataType.BIKE_LIGHT && data instanceof BikeLightInfo info) {
                emittedLightInfos.add(info);
            }
        }

        void deliverStatusBroadcast(int lightIndex, int lightType, int beam, int mode, int echoedSeq) {
            transportHandler.processAntMessage(
                    MessageFromAntType.BROADCAST_DATA,
                    broadcastParcel(buildLightStatesPage(lightIndex, lightType, beam, mode, echoedSeq)));
        }

        void deliverEvent(EventCode eventCode) {
            transportHandler.processAntMessage(MessageFromAntType.CHANNEL_EVENT, eventParcel(eventCode));
        }

        void sendCommand(BikeLightCommand command) {
            transportHandler.getDeviceProfileHandler().sendCommand(CommandType.BIKE_LIGHT_MODE, command);
        }

        BikeLightInfo lastEmittedInfo() {
            return emittedLightInfos.isEmpty() ? null : emittedLightInfos.get(emittedLightInfos.size() - 1);
        }
    }

    @Test
    void singleCommandIsDelivered() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);

        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);

        assertEquals(1, h.sentAckPayloads.size());
        byte[] pkt = h.sentAckPayloads.get(0);
        assertEquals(PAGE_LIGHT_SETTINGS, pkt[0] & 0xFF);
        assertEquals(1, pkt[1] & 0x3F);
        assertEquals(1, (pkt[6] >> 2) & 0x3F); // mode 1 (steady high)
        assertEquals(BEAM_NORMAL, pkt[6] & 0x03);

        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 1, pkt[3] & 0xFF);

        BikeLightInfo latest = h.lastEmittedInfo();
        assertNotNull(latest);
        assertTrue(latest.isActive());
        assertTrue(latest.isConfirmed());
        assertEquals(1, latest.getModeNumber());
    }

    @Test
    void steadyHighThenFlashRapidly_bothDeliveredWhenBroadcastArrivesBeforeCompletion() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);

        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        h.sendCommand(BikeLightCommand.FLASH);

        // First broadcast sends command 1 (STEADY_HIGH)
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size());
        assertEquals(1, (h.sentAckPayloads.get(0)[6] >> 2) & 0x3F);

        // Next broadcast arrives BEFORE TRANSFER_TX_COMPLETED of command 1 (exact F-01 race!)
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size(), "Must NOT pop or overwrite in-flight command 1");

        // Now completion arrives for command 1 -> immediately dispatches command 2 (FLASH)
        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);
        assertEquals(2, h.sentAckPayloads.size());
        assertEquals(7, (h.sentAckPayloads.get(1)[6] >> 2) & 0x3F); // mode 7 (flash)
    }

    @Test
    void lightOnTogglePressedTwiceAtOnce_endsOn() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 1, 0);

        // Double press toggle when light is ON -> OFF then ON
        h.sendCommand(BikeLightCommand.TOGGLE);
        h.sendCommand(BikeLightCommand.TOGGLE);

        // Broadcast sends OFF
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 1, 0);
        assertEquals(1, h.sentAckPayloads.size());
        assertEquals(BEAM_OFF, h.sentAckPayloads.get(0)[6] & 0x03);
        assertEquals(0, (h.sentAckPayloads.get(0)[6] >> 2) & 0x3F);

        // Broadcast arrives before completion
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 1, 0);
        assertEquals(1, h.sentAckPayloads.size());

        // Completion triggers second command (ON, restoring mode 1)
        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);
        assertEquals(2, h.sentAckPayloads.size());
        byte[] secondPkt = h.sentAckPayloads.get(1);
        assertEquals(BEAM_NORMAL, secondPkt[6] & 0x03);
        assertEquals(1, (secondPkt[6] >> 2) & 0x3F);

        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 1, secondPkt[3] & 0xFF);

        assertTrue(h.lastEmittedInfo().isActive());
        assertTrue(h.lastEmittedInfo().isConfirmed());
    }

    @Test
    void sameTwoCommands_completionArrivesBeforeBroadcast_bothDelivered() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);

        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        h.sendCommand(BikeLightCommand.FLASH);

        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size());

        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);
        assertEquals(2, h.sentAckPayloads.size());
        assertEquals(1, (h.sentAckPayloads.get(0)[6] >> 2) & 0x3F);
        assertEquals(7, (h.sentAckPayloads.get(1)[6] >> 2) & 0x3F);
    }

    @Test
    void sendThrowsThenNewCommand_bothDelivered() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);

        h.throwOnNextSends = 1;
        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        // Broadcast attempts send -> throws -> unsentAcknowledgedData retains STEADY_HIGH
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(0, h.sentAckPayloads.size());

        // Enqueue a second command before the next broadcast
        h.sendCommand(BikeLightCommand.FLASH);

        // Next broadcast retries retained STEADY_HIGH successfully
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size());
        assertEquals(1, (h.sentAckPayloads.get(0)[6] >> 2) & 0x3F);

        // Completion dispatches FLASH
        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);
        assertEquals(2, h.sentAckPayloads.size());
        assertEquals(7, (h.sentAckPayloads.get(1)[6] >> 2) & 0x3F);
    }

    @Test
    void fourRadioFailures_dropsAfterFourAttemptsAndProceedsToNextCommand() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);

        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        h.sendCommand(BikeLightCommand.FLASH);

        // Initial attempt (1)
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size());

        // 3 retries -> attempts 2, 3, 4
        h.deliverEvent(EventCode.TRANSFER_TX_FAILED);
        h.deliverEvent(EventCode.TRANSFER_TX_FAILED);
        h.deliverEvent(EventCode.TRANSFER_TX_FAILED);
        assertEquals(4, h.sentAckPayloads.size());
        for (int i = 0; i < 4; i++) {
            assertEquals(1, (h.sentAckPayloads.get(i)[6] >> 2) & 0x3F);
        }

        // 4th failure drops STEADY_HIGH and immediately dispatches FLASH
        h.deliverEvent(EventCode.TRANSFER_TX_FAILED);
        assertEquals(5, h.sentAckPayloads.size());
        assertEquals(7, (h.sentAckPayloads.get(4)[6] >> 2) & 0x3F);
    }

    @Test
    void inFlightAckWatchdogTimeout_recoversAndSendsNextCommand() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);

        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        h.sendCommand(BikeLightCommand.FLASH);

        // Send STEADY_HIGH at t=1000ms; radio never sends COMPLETED or FAILED
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size());

        // At t=2500ms (elapsed=1500ms < 2500ms), still waiting
        h.clock.set(2_500L);
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size());

        // At t=3600ms (elapsed=2600ms >= 2500ms), watchdog clears stuck transfer and sends FLASH
        h.clock.set(3_600L);
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(2, h.sentAckPayloads.size());
        assertEquals(7, (h.sentAckPayloads.get(1)[6] >> 2) & 0x3F);
    }

    @Test
    void pressBeforeFirstStatusPage_lightAtIndex3_heldAndDeliveredWithoutRenumbering() {
        Harness h = new Harness();

        // Press before any Page 1 status page has been received
        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        assertEquals(0, h.sentAckPayloads.size(), "Must not send anything before knowing light index");

        // First Page 1 arrives reporting light already assigned index 3 in Karoo's light network
        h.deliverStatusBroadcast(3, BikeLightInfo.LIGHT_TYPE_TAILLIGHT, BEAM_OFF, 0, 0);

        // Next broadcast drains the deferred command
        h.deliverStatusBroadcast(3, BikeLightInfo.LIGHT_TYPE_TAILLIGHT, BEAM_OFF, 0, 0);

        assertEquals(1, h.sentAckPayloads.size(), "Must NOT emit Page 33 Connect when light already has index 3");
        byte[] pkt = h.sentAckPayloads.get(0);
        assertEquals(PAGE_LIGHT_SETTINGS, pkt[0] & 0xFF);
        assertEquals(3, pkt[1] & 0x3F, "Must target light's actual index 3 without renumbering to 1");
        assertEquals(1, (pkt[6] >> 2) & 0x3F);
    }

    @Test
    void passiveLightAtIndex0_doesNotSendUnsolicitedConnect_connectsOnlyOnCommand() {
        Harness h = new Harness();

        // Multiple passive Page 1 broadcasts with lightIndex = 0
        h.deliverStatusBroadcast(0, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        h.deliverStatusBroadcast(0, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(0, h.sentAckPayloads.size(), "Passive listening must NOT transmit Page 33 Connect");

        // Explicit command sends Page 33 Connect then Page 34 Settings
        h.sendCommand(BikeLightCommand.STEADY_HIGH);
        h.deliverStatusBroadcast(0, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(1, h.sentAckPayloads.size());
        assertEquals(PAGE_CONNECT_COMMAND, h.sentAckPayloads.get(0)[0] & 0xFF);

        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);
        assertEquals(2, h.sentAckPayloads.size());
        assertEquals(PAGE_LIGHT_SETTINGS, h.sentAckPayloads.get(1)[0] & 0xFF);
        assertEquals(1, h.sentAckPayloads.get(1)[1] & 0x3F);
    }

    @Test
    void secondarySubLightStatusPageIgnored_preservesPrimaryLightState() {
        Harness h = new Harness();

        // Primary light (index 1) is ON in mode 1
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 1, 0);
        assertTrue(h.lastEmittedInfo().isActive());

        // Secondary sub-light (index 2) reports OFF -> must be ignored
        int countBefore = h.emittedLightInfos.size();
        h.deliverStatusBroadcast(2, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertEquals(countBefore, h.emittedLightInfos.size());

        // Toggle must still see primary light as ON and turn index 1 OFF
        h.sendCommand(BikeLightCommand.TOGGLE);
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 1, 0);
        assertEquals(1, h.sentAckPayloads.size());
        assertEquals(1, h.sentAckPayloads.get(0)[1] & 0x3F);
        assertEquals(BEAM_OFF, h.sentAckPayloads.get(0)[6] & 0x03);
    }

    @Test
    void optimisticStateMarkedUnconfirmedUntilEchoedSequenceMatches() {
        Harness h = new Harness();
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertTrue(h.lastEmittedInfo().isConfirmed());

        h.sendCommand(BikeLightCommand.FLASH);
        // Optimistic emission immediately after command is unconfirmed
        assertFalse(h.lastEmittedInfo().isConfirmed());
        assertEquals(7, h.lastEmittedInfo().getModeNumber());

        // Broadcast sends packet and echoes stale sequence 0 -> still unconfirmed
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_OFF, 0, 0);
        assertFalse(h.lastEmittedInfo().isConfirmed());

        int expectedSeq = h.sentAckPayloads.get(0)[3] & 0xFF;
        h.deliverEvent(EventCode.TRANSFER_TX_COMPLETED);

        // Broadcast echoing matching sequence confirms the new mode
        h.deliverStatusBroadcast(1, BikeLightInfo.LIGHT_TYPE_HEADLIGHT, BEAM_NORMAL, 7, expectedSeq);
        assertTrue(h.lastEmittedInfo().isConfirmed());
        assertEquals(7, h.lastEmittedInfo().getModeNumber());
    }
}
