package com.valterc.ki2.input;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;

import com.valterc.ki2.data.action.KarooAction;
import com.valterc.ki2.data.action.KarooActionEvent;
import com.valterc.ki2.data.device.DeviceId;
import com.valterc.ki2.data.preferences.PreferencesView;
import com.valterc.ki2.karoo.Ki2ExtensionContext;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

import io.hammerhead.karooext.models.TurnScreenOn;

@SuppressLint("LogNotTimber")
@SuppressWarnings("FieldCanBeLocal")
public class ActionManager {

    private static final long REPLICATED_MEDIA_ACTION_SPACING_MS = 70L;

    private final Ki2ExtensionContext context;
    private final ActionAdapter actionAdapter;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean switchesTurnScreenOn;

    private final Consumer<PreferencesView> onPreferences = this::onPreferences;
    private final BiConsumer<DeviceId, KarooActionEvent> onAction = this::onAction;

    public ActionManager(Ki2ExtensionContext context) {
        this.context = context;
        this.actionAdapter = new ActionAdapter(context);

        context.getServiceClient().registerPreferencesWeakListener(onPreferences);
        context.getServiceClient().registerActionEventWeakListener(onAction);
    }

    private void onPreferences(PreferencesView preferencesView) {
        switchesTurnScreenOn = preferencesView.isSwitchTurnScreenOn(context.getContext());
        MediaControlHandler mediaControlHandler = actionAdapter.getMediaControlHandler();
        mediaControlHandler.setTargetBluetoothDeviceAddress(
                preferencesView.getSwitchBluetoothMediaRemoteDevice(context.getContext()));
        mediaControlHandler.setBluetoothRemoteEnabled(
                preferencesView.isSwitchBluetoothMediaRemote(context.getContext()));
    }

    public void setSystemConnected(boolean connected) {
        actionAdapter.getMediaControlHandler().setSystemConnected(connected);
    }

    public void dispose() {
        mainHandler.removeCallbacksAndMessages(null);
        actionAdapter.getMediaControlHandler().dispose();
        actionAdapter.getBikeLightAndExtensionHandler().dispose();
    }

    public BikeLightAndExtensionHandler getBikeLightAndExtensionHandler() {
        return actionAdapter.getBikeLightAndExtensionHandler();
    }

    private static boolean isMediaAction(KarooAction action) {
        return action == KarooAction.VIRTUAL_MEDIA_PLAY_PAUSE
                || action == KarooAction.VIRTUAL_MEDIA_NEXT
                || action == KarooAction.VIRTUAL_MEDIA_PREVIOUS
                || action == KarooAction.VIRTUAL_MEDIA_VOLUME_UP
                || action == KarooAction.VIRTUAL_MEDIA_VOLUME_DOWN;
    }

    private void onAction(DeviceId deviceId, KarooActionEvent karooActionEvent) {
        if (switchesTurnScreenOn) {
            context.getKarooSystem().dispatch(TurnScreenOn.INSTANCE);
        }

        int replicate = karooActionEvent.getReplicate();
        if (replicate > 1 && isMediaAction(karooActionEvent.getAction())) {
            for (int i = 0; i < replicate; i++) {
                long delayMs = i * REPLICATED_MEDIA_ACTION_SPACING_MS;
                if (delayMs == 0L) {
                    actionAdapter.handleVirtualKeyEvent(karooActionEvent);
                } else {
                    mainHandler.postDelayed(() -> actionAdapter.handleVirtualKeyEvent(karooActionEvent), delayMs);
                }
            }
            return;
        }

        for (int i = 0; i < replicate; i++) {
            actionAdapter.handleVirtualKeyEvent(karooActionEvent);
        }
    }
}
