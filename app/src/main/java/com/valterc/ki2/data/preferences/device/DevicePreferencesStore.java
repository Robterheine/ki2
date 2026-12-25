package com.valterc.ki2.data.preferences.device;

import android.content.Context;

import com.valterc.ki2.data.device.DeviceId;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

public class DevicePreferencesStore {

    private final Context context;
    private final BiConsumer<DeviceId, DevicePreferencesView> preferencesListener;
    private final Map<DeviceId, DevicePreferencesEntry> preferencesEntryMap;

    public DevicePreferencesStore(Context context, BiConsumer<DeviceId, DevicePreferencesView> preferencesListener) {
        this.context = context;
        this.preferencesListener = preferencesListener;
        this.preferencesEntryMap = new ConcurrentHashMap<>();
    }

    public void setDevices(Collection<DeviceId> devices) {
        for (DeviceId deviceId : new ArrayList<>(preferencesEntryMap.keySet())) {
            if (!devices.contains(deviceId)) {
                DevicePreferencesEntry devicePreferencesEntry = preferencesEntryMap.remove(deviceId);
                if (devicePreferencesEntry != null) {
                    devicePreferencesEntry.dispose();
                }
            }
        }

        devices.forEach(deviceId ->
                preferencesEntryMap.computeIfAbsent(deviceId, key -> new DevicePreferencesEntry(context, key, this::onDevicePreferences)));
    }

    private void onDevicePreferences(DeviceId deviceId, DevicePreferencesView devicePreferencesView) {
        preferencesListener.accept(deviceId, devicePreferencesView);
    }

    public DevicePreferencesView getDevicePreferences(DeviceId deviceId) {
        DevicePreferencesEntry devicePreferencesEntry = preferencesEntryMap.get(deviceId);
        if (devicePreferencesEntry != null) {
            return devicePreferencesEntry.getDevicePreferences();
        }

        return new DevicePreferencesView(context, deviceId);
    }

    public Map<DeviceId, DevicePreferencesView> getDevicePreferences() {
        return preferencesEntryMap.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, value -> value.getValue().getDevicePreferences()));
    }

    public void deletePreferences(DeviceId deviceId) {
        DevicePreferencesEntry devicePreferencesEntry = preferencesEntryMap.remove(deviceId);
        if (devicePreferencesEntry != null) {
            devicePreferencesEntry.delete(context);
        }
    }

    public void dispose() {
        for (DeviceId deviceId : new ArrayList<>(preferencesEntryMap.keySet())) {
            DevicePreferencesEntry entry = preferencesEntryMap.remove(deviceId);
            if (entry != null) {
                entry.dispose();
            }
        }
    }

}
