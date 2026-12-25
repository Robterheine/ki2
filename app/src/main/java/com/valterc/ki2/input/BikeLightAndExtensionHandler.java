package com.valterc.ki2.input;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.valterc.ki2.R;
import com.valterc.ki2.data.connection.ConnectionDataInfo;
import com.valterc.ki2.data.device.DeviceId;
import com.valterc.ki2.data.device.DeviceType;
import com.valterc.ki2.data.info.DataInfo;
import com.valterc.ki2.data.info.DataType;
import com.valterc.ki2.data.lights.BikeLightCommand;
import com.valterc.ki2.data.lights.BikeLightInfo;
import com.valterc.ki2.data.preferences.device.DevicePreferencesView;
import com.valterc.ki2.karoo.Ki2ExtensionContext;
import com.valterc.ki2.karoo.extensions.KarooBonusActionDiscovery;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import io.hammerhead.karooext.aidl.IKarooExtension;
import io.hammerhead.karooext.models.InRideAlert;
import timber.log.Timber;

public class BikeLightAndExtensionHandler {

    private static final long IDLE_UNBIND_DELAY_MS = 5_000L;
    private static final long CONFIRMATION_TIMEOUT_MS = 2_500L;

    private final Ki2ExtensionContext extensionContext;
    private final Handler mainHandler;
    private final Map<ComponentName, BoundExtensionConnection> boundExtensions;
    private boolean disposed;

    @Nullable
    private PendingLightConfirmation pendingConfirmation;

    private final BiConsumer<DeviceId, ConnectionDataInfo> connectionDataInfoListener = this::onConnectionDataInfo;

    private final Runnable confirmationTimeoutRunnable = this::onConfirmationTimeout;

    private void onConfirmationTimeout() {
        PendingLightConfirmation current = pendingConfirmation;
        if (current == null || disposed) {
            return;
        }
        clearPendingConfirmation();
        Context context = extensionContext.getContext();
        int confirmed = current.confirmedDevices.size();
        if (confirmed == 0) {
            showLightAlertMessage(context.getString(R.string.text_bike_lights_status_unconfirmed));
        } else {
            showLightAlertMessage(context.getString(R.string.text_bike_lights_status_partial, confirmed, current.totalExpected));
        }
    }

    public BikeLightAndExtensionHandler(@NonNull Ki2ExtensionContext extensionContext) {
        this.extensionContext = extensionContext;
        this.mainHandler = new Handler(Looper.getMainLooper());
        this.boundExtensions = new HashMap<>();
    }

    public void handleBikeLightCommand(@NonNull BikeLightCommand command) {
        int commandedCount = extensionContext.getServiceClient().sendBikeLightCommand(command);
        if (commandedCount > 0) {
            int enabledLightsCount = countEnabledBikeLights(commandedCount);
            startConfirmationTracking(command, commandedCount, Math.max(commandedCount, enabledLightsCount));
            return;
        }

        Context context = extensionContext.getContext();
        if ((command == BikeLightCommand.TOGGLE || command == BikeLightCommand.CYCLE_MODE)
                && KarooBonusActionDiscovery.isLightOnKarooInstalled(context)) {
            executeBroadcastAction(KarooBonusActionDiscovery.LIGHT_ON_ACTION_TOGGLE);
            return;
        }

        showLightAlert(R.string.text_no_bike_light_connected);
    }

    private int countEnabledBikeLights(int fallbackCount) {
        List<DeviceId> savedDevices = extensionContext.getServiceClient().getSavedDevices();
        if (savedDevices == null) {
            return fallbackCount;
        }
        int enabled = 0;
        Context context = extensionContext.getContext();
        for (DeviceId deviceId : savedDevices) {
            if (deviceId.getDeviceType() != DeviceType.ANT_BIKE_LIGHT) {
                continue;
            }
            DevicePreferencesView prefs = extensionContext.getServiceClient().getDevicePreferences(deviceId);
            if (prefs == null || prefs.isEnabled(context)) {
                enabled++;
            }
        }
        return enabled;
    }

    private void startConfirmationTracking(@NonNull BikeLightCommand command, int commandedCount, int totalExpected) {
        mainHandler.post(() -> {
            if (disposed) {
                return;
            }
            clearPendingConfirmation();
            pendingConfirmation = new PendingLightConfirmation(command, commandedCount, totalExpected);
            extensionContext.getServiceClient().registerConnectionDataInfoWeakListener(connectionDataInfoListener);
            mainHandler.postDelayed(confirmationTimeoutRunnable, CONFIRMATION_TIMEOUT_MS);
        });
    }

    private void clearPendingConfirmation() {
        mainHandler.removeCallbacks(confirmationTimeoutRunnable);
        if (pendingConfirmation != null) {
            pendingConfirmation = null;
            extensionContext.getServiceClient().unregisterConnectionDataInfoWeakListener(connectionDataInfoListener);
        }
    }

    private void onConnectionDataInfo(DeviceId deviceId, ConnectionDataInfo info) {
        PendingLightConfirmation current = pendingConfirmation;
        if (current == null || disposed || deviceId == null || deviceId.getDeviceType() != DeviceType.ANT_BIKE_LIGHT) {
            return;
        }
        DataInfo dataInfo = (info != null && info.getDataMap() != null)
                ? info.getDataMap().get(DataType.BIKE_LIGHT)
                : null;
        BikeLightInfo lightInfo = (dataInfo != null && dataInfo.getValue() instanceof BikeLightInfo)
                ? (BikeLightInfo) dataInfo.getValue()
                : null;
        if (lightInfo == null || !lightInfo.isConfirmed()) {
            return;
        }
        if (!matchesExpectedCommand(current.command, lightInfo)) {
            return;
        }

        current.confirmedDevices.add(deviceId);
        current.lastConfirmedInfo = lightInfo;

        if (current.confirmedDevices.size() >= current.commandedCount) {
            clearPendingConfirmation();
            Context context = extensionContext.getContext();
            if (current.totalExpected > current.commandedCount) {
                showLightAlertMessage(context.getString(
                        R.string.text_bike_lights_status_partial,
                        current.confirmedDevices.size(),
                        current.totalExpected));
            } else {
                showLightAlert(resolveConfirmedFeedbackResId(current.command, current.lastConfirmedInfo));
            }
        }
    }

    private static boolean matchesExpectedCommand(@NonNull BikeLightCommand command, @NonNull BikeLightInfo info) {
        return switch (command) {
            case OFF -> !info.isActive();
            case STEADY_HIGH, STEADY_LOW, FLASH, TURN_ON, CYCLE_MODE -> info.isActive();
            default -> true;
        };
    }

    @StringRes
    private static int resolveConfirmedFeedbackResId(@NonNull BikeLightCommand command, @Nullable BikeLightInfo confirmedInfo) {
        if (confirmedInfo != null && !confirmedInfo.isActive()) {
            return R.string.text_bike_lights_status_off;
        }
        return switch (command) {
            case STEADY_HIGH -> R.string.text_bike_lights_status_steady_high;
            case STEADY_LOW -> R.string.text_bike_lights_status_steady_low;
            case FLASH -> R.string.text_bike_lights_status_flash;
            case CYCLE_MODE -> R.string.text_bike_lights_status_next_mode;
            case OFF -> R.string.text_bike_lights_status_off;
            case TURN_ON -> R.string.text_bike_lights_status_on;
            default -> confirmedInfo != null && confirmedInfo.isActive()
                    ? R.string.text_bike_lights_status_on
                    : R.string.text_bike_lights_status_toggled;
        };
    }

    public void executeBonusAction(@Nullable String payload) {
        if (payload == null || payload.isEmpty()) {
            return;
        }

        int separatorIndex = payload.indexOf(':');
        if (separatorIndex <= 0 || separatorIndex >= payload.length() - 1) {
            Timber.w("Invalid extension bonus action payload: %s", payload);
            return;
        }

        String componentString = payload.substring(0, separatorIndex);
        String actionId = payload.substring(separatorIndex + 1);
        ComponentName componentName = ComponentName.unflattenFromString(componentString);
        if (componentName == null) {
            Timber.w("Unable to resolve component from bonus action payload: %s", payload);
            return;
        }

        invokeExtensionBonusAction(componentName, actionId, true);
    }

    public void executeBroadcastAction(@Nullable String intentAction) {
        if (!KarooBonusActionDiscovery.isAllowedBroadcastAction(intentAction)) {
            Timber.w("Rejected unallowlisted extension broadcast action: %s", intentAction);
            return;
        }

        try {
            Intent intent = new Intent(intentAction);
            intent.setPackage(KarooBonusActionDiscovery.LIGHT_ON_KAROO_PACKAGE);
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            extensionContext.getContext().sendBroadcast(intent);
            Timber.i("Dispatched extension broadcast action: %s", intentAction);
        } catch (Exception e) {
            Timber.e(e, "Unable to dispatch extension broadcast action: %s", intentAction);
        }
    }

    private void invokeExtensionBonusAction(@NonNull ComponentName componentName, @NonNull String actionId, boolean allowRetry) {
        mainHandler.post(() -> {
            if (disposed) {
                return;
            }

            BoundExtensionConnection existing = boundExtensions.get(componentName);
            if (existing != null) {
                existing.dispatchOrQueue(actionId, allowRetry);
                return;
            }

            BoundExtensionConnection connection = new BoundExtensionConnection(componentName);
            connection.dispatchOrQueue(actionId, allowRetry);

            Intent bindIntent = new Intent(KarooBonusActionDiscovery.ACTION_KAROO_EXTENSION);
            bindIntent.setComponent(componentName);

            boolean bound = false;
            try {
                bound = extensionContext.getContext().bindService(bindIntent, connection, Context.BIND_AUTO_CREATE);
            } catch (Exception e) {
                Timber.e(e, "Failed to bind to Karoo extension %s", componentName);
            }

            if (bound) {
                boundExtensions.put(componentName, connection);
                connection.scheduleIdleUnbind();
            } else {
                Timber.w("Could not bind to Karoo extension %s for bonus action %s", componentName, actionId);
                try {
                    extensionContext.getContext().unbindService(connection);
                } catch (Exception ignored) {
                    // Not bound
                }
            }
        });
    }

    public void dispose() {
        Runnable cleanup = () -> {
            disposed = true;
            clearPendingConfirmation();
            for (BoundExtensionConnection connection : new ArrayList<>(boundExtensions.values())) {
                connection.unbindAndClear();
            }
            boundExtensions.clear();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanup.run();
        } else {
            mainHandler.post(cleanup);
        }
    }

    private void showLightAlert(@StringRes int messageResId) {
        showLightAlertMessage(extensionContext.getContext().getString(messageResId));
    }

    private void showLightAlertMessage(@NonNull String message) {
        Context context = extensionContext.getContext();
        extensionContext.getKarooSystem().dispatch(
                new InRideAlert(
                        "ki2-bike-lights",
                        R.drawable.ic_light,
                        context.getString(R.string.text_bike_lights),
                        message,
                        2500L,
                        R.color.ki2_surface,
                        R.color.ki2_text_primary));
    }

    private static final class PendingLightConfirmation {
        final BikeLightCommand command;
        final int commandedCount;
        final int totalExpected;
        final Set<DeviceId> confirmedDevices = new HashSet<>();
        @Nullable
        BikeLightInfo lastConfirmedInfo;

        PendingLightConfirmation(BikeLightCommand command, int commandedCount, int totalExpected) {
            this.command = command;
            this.commandedCount = commandedCount;
            this.totalExpected = totalExpected;
        }
    }

    private final class BoundExtensionConnection implements ServiceConnection {
        private final ComponentName componentName;
        private final List<String> pendingActionIds = new ArrayList<>();
        private final Runnable idleUnbindRunnable = this::unbindAndClear;
        private IKarooExtension extensionBinder;

        BoundExtensionConnection(ComponentName componentName) {
            this.componentName = componentName;
        }

        void scheduleIdleUnbind() {
            mainHandler.removeCallbacks(idleUnbindRunnable);
            mainHandler.postDelayed(idleUnbindRunnable, IDLE_UNBIND_DELAY_MS);
        }

        void unbindAndClear() {
            mainHandler.removeCallbacks(idleUnbindRunnable);
            extensionBinder = null;
            pendingActionIds.clear();
            boundExtensions.remove(componentName, this);
            try {
                extensionContext.getContext().unbindService(this);
            } catch (Exception ignored) {
                // Already unbound
            }
        }

        void dispatchOrQueue(String actionId, boolean allowRetry) {
            scheduleIdleUnbind();
            if (extensionBinder != null) {
                try {
                    extensionBinder.onBonusAction(actionId);
                    Timber.i("Invoked onBonusAction(%s) on %s", actionId, componentName);
                    return;
                } catch (RemoteException e) {
                    Timber.w(e, "RemoteException invoking onBonusAction(%s) on %s", actionId, componentName);
                    unbindAndClear();
                    if (allowRetry && !disposed) {
                        invokeExtensionBonusAction(componentName, actionId, false);
                    }
                    return;
                }
            }
            pendingActionIds.add(actionId);
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            mainHandler.post(() -> {
                if (disposed || boundExtensions.get(componentName) != this) {
                    unbindAndClear();
                    return;
                }

                extensionBinder = IKarooExtension.Stub.asInterface(service);
                List<String> actionsToRun = new ArrayList<>(pendingActionIds);
                pendingActionIds.clear();

                for (String actionId : actionsToRun) {
                    try {
                        extensionBinder.onBonusAction(actionId);
                        Timber.i("Invoked queued onBonusAction(%s) on %s", actionId, componentName);
                    } catch (Exception e) {
                        Timber.e(e, "Unable to invoke onBonusAction(%s) on %s", actionId, componentName);
                    }
                }
                scheduleIdleUnbind();
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mainHandler.post(this::unbindAndClear);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            mainHandler.post(this::unbindAndClear);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            Timber.w("Extension %s returned null binding; cleaning up", componentName);
            mainHandler.post(this::unbindAndClear);
        }
    }
}
