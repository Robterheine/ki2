package com.valterc.ki2.input;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import timber.log.Timber;

@RequiresApi(Build.VERSION_CODES.P)
public class BluetoothHidMediaController {

    public static final byte KEY_PLAY_PAUSE = (byte) 0x01;
    public static final byte KEY_NEXT_TRACK = (byte) 0x02;
    public static final byte KEY_PREVIOUS_TRACK = (byte) 0x04;
    public static final byte KEY_VOLUME_UP = (byte) 0x08;
    public static final byte KEY_VOLUME_DOWN = (byte) 0x10;

    private static final byte REPORT_ID = 1;
    private static final long KEY_RELEASE_DELAY_MS = 35L;
    private static final long KEY_RELEASE_RETRY_DELAY_MS = 25L;
    private static final int MAX_KEY_RELEASE_RETRIES = 3;

    private static final byte[] HID_CONSUMER_DESCRIPTOR = new byte[]{
            (byte) 0x05, (byte) 0x0C,       // Usage Page (Consumer)
            (byte) 0x09, (byte) 0x01,       // Usage (Consumer Control)
            (byte) 0xA1, (byte) 0x01,       // Collection (Application)
            (byte) 0x85, REPORT_ID,         //   Report ID (1)
            (byte) 0x15, (byte) 0x00,       //   Logical Minimum (0)
            (byte) 0x25, (byte) 0x01,       //   Logical Maximum (1)
            (byte) 0x75, (byte) 0x01,       //   Report Size (1)
            (byte) 0x95, (byte) 0x05,       //   Report Count (5)
            (byte) 0x09, (byte) 0xCD,       //   Usage (Play/Pause)
            (byte) 0x09, (byte) 0xB5,       //   Usage (Scan Next Track)
            (byte) 0x09, (byte) 0xB6,       //   Usage (Scan Previous Track)
            (byte) 0x09, (byte) 0xE9,       //   Usage (Volume Increment)
            (byte) 0x09, (byte) 0xEA,       //   Usage (Volume Decrement)
            (byte) 0x81, (byte) 0x02,       //   Input (Data, Variable, Absolute)
            (byte) 0x75, (byte) 0x03,       //   Report Size (3)
            (byte) 0x95, (byte) 0x01,       //   Report Count (1)
            (byte) 0x81, (byte) 0x03,       //   Input (Constant, Variable, Absolute)
            (byte) 0xC0                     // End Collection
    };

    private final Context context;
    private final Object stateLock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService callbackExecutor = Executors.newSingleThreadExecutor();
    private final Executor safeCallbackExecutor = command -> {
        if (disposed || callbackExecutor.isShutdown()) {
            return;
        }
        try {
            callbackExecutor.execute(command);
        } catch (RejectedExecutionException ignored) {
            // Executor already shutting down
        }
    };

    private volatile boolean disposed;
    private boolean started;
    private boolean appRegistered;
    private boolean keyPressActive;
    private int autoCandidateCursor;
    @Nullable
    private String targetDeviceAddress;
    @Nullable
    private BluetoothHidDevice hidDevice;
    @Nullable
    private BluetoothDevice connectedHost;

    private final Runnable releaseKeyRunnable = () -> releaseActiveKeyWithRetry(0);

    private final BluetoothHidDevice.Callback hidCallback = new BluetoothHidDevice.Callback() {
        @Override
        @SuppressLint("MissingPermission")
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean registered) {
            synchronized (stateLock) {
                appRegistered = registered;
                Timber.i("Bluetooth HID media remote registered: %s", registered);

                if (!registered || !started || disposed) {
                    connectedHost = null;
                    return;
                }

                BluetoothHidDevice deviceProxy = hidDevice;
                if (deviceProxy == null || !hasBluetoothConnectPermission(context)) {
                    return;
                }

                try {
                    if (pluggedDevice != null && isAllowedHost(pluggedDevice)) {
                        deviceProxy.connect(pluggedDevice);
                    } else {
                        connectToBondedPhoneLocked();
                    }
                } catch (SecurityException | RuntimeException e) {
                    Timber.w(e, "Unable to initiate Bluetooth HID host connection on app status change");
                }
            }
        }

        @Override
        @SuppressLint("MissingPermission")
        public void onConnectionStateChanged(BluetoothDevice device, int state) {
            synchronized (stateLock) {
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    if (device == null || !isAllowedHost(device)) {
                        Timber.w("Rejecting unauthorized or unpinned Bluetooth HID host connection");
                        BluetoothHidDevice proxy = hidDevice;
                        if (proxy != null && device != null && hasBluetoothConnectPermission(context)) {
                            try {
                                proxy.disconnect(device);
                            } catch (SecurityException | RuntimeException ignored) {
                                // Ignore disconnect error
                            }
                        }
                        return;
                    }
                    connectedHost = device;
                    Timber.i("Bluetooth HID media remote connected to phone");
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    if (device != null && device.equals(connectedHost)) {
                        connectedHost = null;
                        keyPressActive = false;
                    }
                    Timber.i("Bluetooth HID media remote disconnected");
                }
            }
        }
    };

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override
        @SuppressLint("MissingPermission")
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile != BluetoothProfile.HID_DEVICE || !(proxy instanceof BluetoothHidDevice hidProxy)) {
                return;
            }

            synchronized (stateLock) {
                if (!started || disposed || !hasBluetoothConnectPermission(context)) {
                    closeProxyQuietly(proxy);
                    return;
                }

                hidDevice = hidProxy;
                BluetoothHidDeviceAppSdpSettings sdpSettings = new BluetoothHidDeviceAppSdpSettings(
                        "Ki2 Di2 Media Remote",
                        "Shimano Di2 Media Control",
                        "Ki2",
                        BluetoothHidDevice.SUBCLASS2_REMOTE_CONTROL,
                        HID_CONSUMER_DESCRIPTOR
                );

                boolean registered = false;
                try {
                    registered = hidProxy.registerApp(sdpSettings, null, null, safeCallbackExecutor, hidCallback);
                } catch (SecurityException | RuntimeException e) {
                    Timber.w(e, "Unable to register Bluetooth HID media app");
                }

                if (!registered) {
                    Timber.w("Bluetooth HID registerApp returned false; releasing proxy");
                    hidDevice = null;
                    appRegistered = false;
                    started = false;
                    closeProxyQuietly(hidProxy);
                }
            }
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                synchronized (stateLock) {
                    hidDevice = null;
                    appRegistered = false;
                    connectedHost = null;
                    keyPressActive = false;
                }
            }
        }
    };

    public BluetoothHidMediaController(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    public static boolean hasBluetoothConnectPermission(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    @SuppressLint("MissingPermission")
    @NonNull
    public static List<BluetoothDevice> getBondedPhoneCandidates(@NonNull Context context) {
        List<BluetoothDevice> result = new ArrayList<>();
        if (!hasBluetoothConnectPermission(context)) {
            return result;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager != null ? manager.getAdapter() : null;
        if (adapter == null) {
            return result;
        }
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null) {
                return result;
            }
            for (BluetoothDevice device : bonded) {
                if (isPhoneCandidate(device)) {
                    result.add(device);
                }
            }
            result.sort(Comparator.comparing(BluetoothDevice::getAddress));
        } catch (SecurityException | RuntimeException e) {
            Timber.w(e, "Unable to list bonded Bluetooth phone candidates");
        }
        return result;
    }

    public void setTargetDeviceAddress(@Nullable String macAddress) {
        String normalized = (macAddress == null || macAddress.trim().isEmpty() || "auto".equalsIgnoreCase(macAddress.trim()))
                ? null
                : macAddress.trim();
        synchronized (stateLock) {
            if ((targetDeviceAddress == null && normalized == null)
                    || (targetDeviceAddress != null && targetDeviceAddress.equalsIgnoreCase(normalized))) {
                return;
            }
            targetDeviceAddress = normalized;
            autoCandidateCursor = 0;

            BluetoothDevice current = connectedHost;
            BluetoothHidDevice proxy = hidDevice;
            if (current != null && normalized != null && !normalized.equalsIgnoreCase(current.getAddress())) {
                if (proxy != null && hasBluetoothConnectPermission(context)) {
                    try {
                        proxy.disconnect(current);
                    } catch (SecurityException | RuntimeException ignored) {
                        // Ignore disconnect failure
                    }
                }
                connectedHost = null;
            }
            if (started && appRegistered && connectedHost == null) {
                connectToBondedPhoneLocked();
            }
        }
    }

    public void start() {
        synchronized (stateLock) {
            if (disposed) {
                return;
            }
            if (started) {
                connectToBondedPhoneLocked();
                return;
            }

            if (!hasBluetoothConnectPermission(context)) {
                Timber.w("Bluetooth connect permission not granted for HID media remote");
                return;
            }

            BluetoothAdapter adapter = getBluetoothAdapter();
            if (adapter == null) {
                return;
            }

            started = true;
            try {
                boolean requested = adapter.getProfileProxy(context, profileListener, BluetoothProfile.HID_DEVICE);
                if (!requested) {
                    started = false;
                    Timber.w("Bluetooth getProfileProxy(HID_DEVICE) returned false");
                }
            } catch (SecurityException | RuntimeException e) {
                started = false;
                Timber.w(e, "Unable to acquire Bluetooth HID profile proxy");
            }
        }
    }

    @SuppressLint("MissingPermission")
    public void stop() {
        synchronized (stateLock) {
            started = false;
            mainHandler.removeCallbacksAndMessages(null);

            BluetoothHidDevice proxy = hidDevice;
            BluetoothDevice host = connectedHost;
            boolean wasKeyPressed = keyPressActive;

            keyPressActive = false;
            hidDevice = null;
            connectedHost = null;

            if (proxy != null) {
                if (wasKeyPressed && host != null && appRegistered && hasBluetoothConnectPermission(context)) {
                    try {
                        proxy.sendReport(host, REPORT_ID, new byte[]{0});
                    } catch (SecurityException | RuntimeException e) {
                        Timber.w(e, "Unable to flush HID key release during stop");
                    }
                }

                try {
                    if (appRegistered && hasBluetoothConnectPermission(context)) {
                        proxy.unregisterApp();
                    }
                } catch (SecurityException | RuntimeException e) {
                    Timber.w(e, "Error unregistering Bluetooth HID media app");
                }

                closeProxyQuietly(proxy);
            }

            appRegistered = false;
        }
    }

    public void dispose() {
        disposed = true;
        stop();
        callbackExecutor.shutdown();
    }

    @SuppressLint("MissingPermission")
    public boolean sendConsumerKey(byte keyMask) {
        synchronized (stateLock) {
            if (!started || disposed || !hasBluetoothConnectPermission(context)) {
                return false;
            }

            BluetoothHidDevice proxy = hidDevice;
            BluetoothDevice host = connectedHost;
            if (proxy == null || !appRegistered) {
                return false;
            }

            if (host == null) {
                connectToBondedPhoneLocked();
                return false;
            }

            try {
                mainHandler.removeCallbacks(releaseKeyRunnable);
                if (keyPressActive) {
                    keyPressActive = false;
                    proxy.sendReport(host, REPORT_ID, new byte[]{0});
                }

                boolean pressed = proxy.sendReport(host, REPORT_ID, new byte[]{keyMask});
                if (pressed) {
                    keyPressActive = true;
                    mainHandler.postDelayed(releaseKeyRunnable, KEY_RELEASE_DELAY_MS);
                    return true;
                }
            } catch (SecurityException | RuntimeException e) {
                Timber.w(e, "Unable to send Bluetooth HID media key");
            }

            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private void releaseActiveKeyWithRetry(int attempt) {
        synchronized (stateLock) {
            BluetoothHidDevice activeProxy = hidDevice;
            BluetoothDevice activeHost = connectedHost;
            if (!keyPressActive || activeProxy == null || activeHost == null || !hasBluetoothConnectPermission(context)) {
                keyPressActive = false;
                return;
            }

            boolean sent = false;
            try {
                sent = activeProxy.sendReport(activeHost, REPORT_ID, new byte[]{0});
            } catch (SecurityException | RuntimeException e) {
                Timber.w(e, "Unable to send HID key release (attempt %d)", attempt + 1);
            }

            if (sent || attempt + 1 >= MAX_KEY_RELEASE_RETRIES || disposed) {
                if (!sent) {
                    Timber.w("Failed to deliver HID key release after %d attempts", attempt + 1);
                }
                keyPressActive = false;
            } else {
                int nextAttempt = attempt + 1;
                mainHandler.postDelayed(() -> releaseActiveKeyWithRetry(nextAttempt), KEY_RELEASE_RETRY_DELAY_MS);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void connectToBondedPhoneLocked() {
        if (!started || !appRegistered || connectedHost != null || disposed || !hasBluetoothConnectPermission(context)) {
            return;
        }

        BluetoothHidDevice proxy = hidDevice;
        BluetoothAdapter adapter = getBluetoothAdapter();
        if (proxy == null || adapter == null || !adapter.isEnabled()) {
            return;
        }

        try {
            Set<BluetoothDevice> bondedDevices = adapter.getBondedDevices();
            if (bondedDevices == null || bondedDevices.isEmpty()) {
                return;
            }

            if (targetDeviceAddress != null) {
                for (BluetoothDevice device : bondedDevices) {
                    if (targetDeviceAddress.equalsIgnoreCase(device.getAddress())
                            && device.getBondState() == BluetoothDevice.BOND_BONDED) {
                        proxy.connect(device);
                        return;
                    }
                }
                Timber.w("Pinned Bluetooth media target device %s is not currently bonded", targetDeviceAddress);
                return;
            }

            List<BluetoothDevice> phoneDevices = new ArrayList<>();
            List<BluetoothDevice> fallbackDevices = new ArrayList<>();
            for (BluetoothDevice device : bondedDevices) {
                if (!isPhoneCandidate(device)) {
                    continue;
                }
                BluetoothClass btClass = device.getBluetoothClass();
                if (btClass != null && btClass.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE) {
                    phoneDevices.add(device);
                } else {
                    fallbackDevices.add(device);
                }
            }

            List<BluetoothDevice> candidates = !phoneDevices.isEmpty() ? phoneDevices : fallbackDevices;
            if (candidates.isEmpty()) {
                return;
            }
            candidates.sort(Comparator.comparing(BluetoothDevice::getAddress));
            BluetoothDevice chosen = candidates.get(autoCandidateCursor % candidates.size());
            autoCandidateCursor = (autoCandidateCursor + 1) % candidates.size();
            proxy.connect(chosen);
        } catch (SecurityException | RuntimeException e) {
            Timber.w(e, "Unable to connect Bluetooth HID media remote to bonded phone");
        }
    }

    @SuppressLint("MissingPermission")
    private boolean isAllowedHost(@NonNull BluetoothDevice device) {
        try {
            if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
                return false;
            }
            if (targetDeviceAddress != null) {
                return targetDeviceAddress.equalsIgnoreCase(device.getAddress());
            }
            return isPhoneCandidate(device);
        } catch (SecurityException | RuntimeException e) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private static boolean isPhoneCandidate(@NonNull BluetoothDevice device) {
        if (device.getType() == BluetoothDevice.DEVICE_TYPE_LE) {
            return false;
        }
        BluetoothClass btClass = device.getBluetoothClass();
        if (btClass == null) {
            return false;
        }
        int major = btClass.getMajorDeviceClass();
        return major == BluetoothClass.Device.Major.PHONE
                || major == BluetoothClass.Device.Major.COMPUTER;
    }

    private void closeProxyQuietly(@NonNull BluetoothProfile proxy) {
        BluetoothAdapter adapter = getBluetoothAdapter();
        if (adapter != null) {
            try {
                adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy);
            } catch (Exception ignored) {
                // Ignore close failure
            }
        }
    }

    @Nullable
    private BluetoothAdapter getBluetoothAdapter() {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        return manager != null ? manager.getAdapter() : null;
    }
}
