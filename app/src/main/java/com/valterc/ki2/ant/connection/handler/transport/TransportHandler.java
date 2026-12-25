package com.valterc.ki2.ant.connection.handler.transport;

import com.dsi.ant.message.ExtendedData;
import com.dsi.ant.message.ResponseCode;
import com.dsi.ant.message.Rssi;
import com.dsi.ant.message.fromant.AcknowledgedDataMessage;
import com.dsi.ant.message.fromant.BroadcastDataMessage;
import com.dsi.ant.message.fromant.ChannelEventMessage;
import com.dsi.ant.message.fromant.ChannelResponseMessage;
import com.dsi.ant.message.fromant.ChannelStatusMessage;
import com.dsi.ant.message.fromant.MessageFromAntType;
import com.dsi.ant.message.ipc.AntMessageParcel;
import com.valterc.ki2.ant.connection.AntDeviceConnection;
import com.valterc.ki2.ant.connection.IDeviceConnectionListener;
import com.valterc.ki2.ant.connection.handler.profile.IDeviceProfileHandler;
import com.valterc.ki2.ant.connection.handler.profile.ProfileHandlerFactory;
import com.valterc.ki2.data.connection.ConnectionStatus;
import com.valterc.ki2.data.device.DeviceId;

import java.util.Arrays;
import java.util.function.LongSupplier;

import timber.log.Timber;

public class TransportHandler implements ITransportHandler {

    private static final int MAX_ACKNOWLEDGED_DATA_RETRIES = 3;
    static final long TIME_MS_ACK_IN_FLIGHT_TIMEOUT = 2_500L;

    interface ChannelAdapter {
        void sendAcknowledgedData(byte[] payload) throws Exception;

        void setBroadcastData(byte[] payload) throws Exception;
    }

    private final DeviceId deviceId;
    private final ChannelAdapter channelAdapter;
    private final IDeviceConnectionListener deviceConnectionListener;
    private final IDeviceProfileHandler profileHandler;
    private final LongSupplier clock;
    private boolean connectionEstablished;
    private boolean antBroadcasting;
    private byte[] acknowledgedDataSent;
    private long acknowledgedDataSentTimestamp;
    private int acknowledgedDataRetries;
    private byte[] unsentAcknowledgedData;
    private int sendAttempts;

    public TransportHandler(DeviceId deviceId, AntDeviceConnection antDeviceConnection, IDeviceConnectionListener deviceConnectionListener) {
        this(deviceId, new ChannelAdapter() {
            @Override
            public void sendAcknowledgedData(byte[] payload) throws Exception {
                antDeviceConnection.sendAcknowledgedData(payload);
            }

            @Override
            public void setBroadcastData(byte[] payload) throws Exception {
                antDeviceConnection.setBroadcastData(payload);
            }
        }, deviceConnectionListener, null, System::currentTimeMillis);
    }

    TransportHandler(
            DeviceId deviceId,
            ChannelAdapter channelAdapter,
            IDeviceConnectionListener deviceConnectionListener,
            IDeviceProfileHandler profileHandlerOverride,
            LongSupplier clock) {
        this.deviceId = deviceId;
        this.channelAdapter = channelAdapter;
        this.deviceConnectionListener = deviceConnectionListener;
        this.clock = clock != null ? clock : System::currentTimeMillis;
        this.profileHandler = profileHandlerOverride != null
                ? profileHandlerOverride
                : ProfileHandlerFactory.buildProfileHandler(deviceId, this, deviceConnectionListener);
    }

    public final void processAntMessage(MessageFromAntType messageFromAntType, AntMessageParcel antMessageParcel) {
        if (messageFromAntType == null || antMessageParcel == null) {
            return;
        }

        switch (messageFromAntType) {
            case BROADCAST_DATA:
                BroadcastDataMessage broadcastDataMessage = new BroadcastDataMessage(antMessageParcel);
                if (!connectionEstablished) {
                    connectionEstablished = true;
                    deviceConnectionListener.onConnectionStatus(deviceId, ConnectionStatus.ESTABLISHED);
                }

                if (!this.antBroadcasting) {
                    setBroadcastData();
                }

                sendAcknowledgedData();

                ExtendedData extendedData = broadcastDataMessage.getExtendedData();
                if (extendedData.hasRssi()) {
                    Rssi rssi = extendedData.getRssi();
                    profileHandler.onRssi(rssi);
                }

                profileHandler.onBroadcastData(broadcastDataMessage);
                break;

            case ACKNOWLEDGED_DATA:
                profileHandler.onAcknowledgedData(new AcknowledgedDataMessage(antMessageParcel));
                break;

            case CHANNEL_EVENT:
                processAntEvent(new ChannelEventMessage(antMessageParcel));
                break;

            case CHANNEL_RESPONSE:
                ChannelResponseMessage channelResponseMessage = new ChannelResponseMessage(antMessageParcel);
                if (channelResponseMessage.getResponseCode() == ResponseCode.RESPONSE_NO_ERROR) {
                    return;
                }
                Timber.d("[%s] Channel response: %s", deviceId, channelResponseMessage);
                break;

            case CHANNEL_STATUS:
                ChannelStatusMessage channelStatusMessage = new ChannelStatusMessage(antMessageParcel);
                Timber.d("[%s] Channel status: %s", deviceId, channelStatusMessage);
                break;

            default:
                Timber.i("[%s] Unhandled message %s from ANT channel", deviceId, messageFromAntType);
        }
    }

    private void processAntEvent(ChannelEventMessage channelEventMessage) {
        Timber.d("[%s] Received ANT message %s: %s", deviceId, channelEventMessage.getEventCode(), channelEventMessage);

        switch (channelEventMessage.getEventCode()) {
            case RX_SEARCH_TIMEOUT:
            case CHANNEL_CLOSED:
                this.connectionEstablished = false;
                this.antBroadcasting = false;
                clearAcknowledgedDataState();
                deviceConnectionListener.onConnectionStatus(deviceId, ConnectionStatus.CLOSED);
                break;

            case RX_FAIL:
            case CHANNEL_COLLISION:
                break;

            case TX:
                setBroadcastData();
                break;

            case TRANSFER_TX_COMPLETED:
                this.acknowledgedDataSent = null;
                this.acknowledgedDataSentTimestamp = 0;
                this.acknowledgedDataRetries = 0;
                sendAcknowledgedData();
                break;

            case TRANSFER_TX_FAILED:
                if (this.acknowledgedDataRetries < MAX_ACKNOWLEDGED_DATA_RETRIES) {
                    this.acknowledgedDataRetries++;
                    resendAcknowledgedData();
                } else {
                    Timber.w("[%s] Dropping acknowledged data after %d failed retries", deviceId, MAX_ACKNOWLEDGED_DATA_RETRIES);
                    this.acknowledgedDataSent = null;
                    this.acknowledgedDataSentTimestamp = 0;
                    this.acknowledgedDataRetries = 0;
                    sendAcknowledgedData();
                }
                break;

            case RX_FAIL_GO_TO_SEARCH:
                this.connectionEstablished = false;
                this.antBroadcasting = false;
                clearAcknowledgedDataState();
                deviceConnectionListener.onConnectionStatus(deviceId, ConnectionStatus.CONNECTING);
                break;

            default:
                Timber.i("[%s] Unhandled ANT channel event %s", deviceId, channelEventMessage);
                break;
        }
    }

    private void setBroadcastData() {
        this.antBroadcasting = false;
        byte[] broadcastData = this.profileHandler.getBroadcastData();
        if (broadcastData != null) {
            try {
                channelAdapter.setBroadcastData(broadcastData);
                this.antBroadcasting = true;
            } catch (Exception e) {
                Timber.e(e, "[%s] Unable to set broadcast data", deviceId);
            }
        }
    }

    private void clearAcknowledgedDataState() {
        this.acknowledgedDataSent = null;
        this.acknowledgedDataSentTimestamp = 0;
        this.acknowledgedDataRetries = 0;
        this.unsentAcknowledgedData = null;
        this.sendAttempts = 0;
    }

    public void resendAcknowledgedData() {
        byte[] acknowledgedData = this.acknowledgedDataSent;
        if (acknowledgedData != null) {
            try {
                this.channelAdapter.sendAcknowledgedData(acknowledgedData);
                this.acknowledgedDataSentTimestamp = this.clock.getAsLong();
            } catch (Exception e) {
                Timber.e(e, "[%s] Unable to resend acknowledged data", deviceId);
                this.acknowledgedDataSent = null;
                this.acknowledgedDataSentTimestamp = 0;
                if (this.acknowledgedDataRetries <= MAX_ACKNOWLEDGED_DATA_RETRIES) {
                    this.unsentAcknowledgedData = acknowledgedData;
                    this.sendAttempts = this.acknowledgedDataRetries;
                } else {
                    this.acknowledgedDataRetries = 0;
                }
            }
        }
    }

    public void sendAcknowledgedData() {
        if (this.acknowledgedDataSent != null) {
            long elapsed = this.clock.getAsLong() - this.acknowledgedDataSentTimestamp;
            if (elapsed < TIME_MS_ACK_IN_FLIGHT_TIMEOUT) {
                return;
            }
            Timber.w("[%s] Timed out waiting for acknowledged transfer outcome after %d ms", deviceId, elapsed);
            this.acknowledgedDataSent = null;
            this.acknowledgedDataSentTimestamp = 0;
            this.acknowledgedDataRetries = 0;
        }

        if (this.unsentAcknowledgedData == null) {
            this.unsentAcknowledgedData = this.profileHandler.getAcknowledgedData();
            this.sendAttempts = 0;
        }

        byte[] acknowledgedData = this.unsentAcknowledgedData;
        if (acknowledgedData == null) {
            return;
        }

        try {
            this.channelAdapter.sendAcknowledgedData(acknowledgedData);
            this.acknowledgedDataSent = Arrays.copyOf(acknowledgedData, acknowledgedData.length);
            this.acknowledgedDataSentTimestamp = this.clock.getAsLong();
            this.acknowledgedDataRetries = 0;
            this.unsentAcknowledgedData = null;
            this.sendAttempts = 0;
        } catch (Exception e) {
            Timber.e(e, "[%s] Unable to send acknowledged data", deviceId);
            if (++this.sendAttempts > MAX_ACKNOWLEDGED_DATA_RETRIES) {
                Timber.w("[%s] Dropping unsent acknowledged data after %d send failures", deviceId, this.sendAttempts);
                this.unsentAcknowledgedData = null;
                this.sendAttempts = 0;
            }
        }
    }

    public IDeviceProfileHandler getDeviceProfileHandler() {
        return profileHandler;
    }

}
