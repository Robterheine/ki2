package com.valterc.ki2.fragments.settings;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.SwitchPreference;
import androidx.recyclerview.widget.RecyclerView;

import com.valterc.ki2.R;
import com.valterc.ki2.input.BluetoothHidMediaController;
import com.valterc.ki2.karoo.extensions.KarooBonusActionDiscovery;
import com.valterc.ki2.services.IKi2Service;
import com.valterc.ki2.services.Ki2Service;
import com.valterc.ki2.views.preference.SwitchListPreference;

import java.util.ArrayList;
import java.util.List;

import timber.log.Timber;

public class SwitchesSettingsFragment extends PreferenceFragmentCompat {

    private SwitchPreference preferenceBluetoothMediaRemote;
    private ListPreference preferenceBluetoothMediaRemoteDevice;
    private final List<SwitchListPreference> switchListPreferences = new ArrayList<>();

    private IKi2Service service;
    private boolean serviceBound;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = IKi2Service.Stub.asInterface(binder);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    private final ActivityResultLauncher<String> bluetoothPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (Boolean.TRUE.equals(granted)) {
                    if (preferenceBluetoothMediaRemote != null) {
                        preferenceBluetoothMediaRemote.setChecked(true);
                    }
                    populateBluetoothDevicePreference();
                } else if (getContext() != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                            && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) {
                        showBluetoothSettingsDialog();
                    } else {
                        Toast.makeText(getContext(), R.string.text_bluetooth_permission, Toast.LENGTH_LONG).show();
                    }
                }
            });

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.preferences_switches, rootKey);

        switchListPreferences.clear();
        collectSwitchListPreferences(getPreferenceScreen());
        for (SwitchListPreference pref : switchListPreferences) {
            pref.setServiceSupplier(() -> service);
        }

        KarooBonusActionDiscovery.discoverActionsAsync(requireContext(), actions -> {
            if (!isAdded()) {
                return;
            }
            for (SwitchListPreference pref : switchListPreferences) {
                pref.setDiscoveredExtensionActions(actions);
            }
        });

        preferenceBluetoothMediaRemote = findPreference(getString(R.string.preference_switch_bluetooth_media_remote));
        preferenceBluetoothMediaRemoteDevice = findPreference(getString(R.string.preference_switch_bluetooth_media_remote_device));

        if (preferenceBluetoothMediaRemote != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                preferenceBluetoothMediaRemote.setVisible(false);
                if (preferenceBluetoothMediaRemoteDevice != null) {
                    preferenceBluetoothMediaRemoteDevice.setVisible(false);
                }
            } else {
                if (!BluetoothHidMediaController.hasBluetoothConnectPermission(requireContext())) {
                    preferenceBluetoothMediaRemote.setChecked(false);
                }

                preferenceBluetoothMediaRemote.setOnPreferenceChangeListener((preference, newValue) -> {
                    if (Boolean.TRUE.equals(newValue)
                            && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                            && !BluetoothHidMediaController.hasBluetoothConnectPermission(requireContext())) {
                        bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT);
                        return false;
                    }
                    return true;
                });

                populateBluetoothDevicePreference();
            }
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        if (!serviceBound) {
            serviceBound = requireContext().bindService(Ki2Service.getIntent(), serviceConnection, Context.BIND_AUTO_CREATE);
        }
        populateBluetoothDevicePreference();
    }

    @Override
    public void onStop() {
        super.onStop();
        if (serviceBound) {
            serviceBound = false;
            service = null;
            try {
                requireContext().unbindService(serviceConnection);
            } catch (IllegalArgumentException ignored) {
                // Already unbound
            }
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        final RecyclerView recyclerView = getListView();
        final Resources resources = getResources();
        float paddingBottom = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 80, resources.getDisplayMetrics());
        recyclerView.setClipToPadding(false);
        recyclerView.setPadding(0, 0, 0, (int) paddingBottom);
    }

    private void collectSwitchListPreferences(@Nullable PreferenceGroup group) {
        if (group == null) {
            return;
        }
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference pref = group.getPreference(i);
            if (pref instanceof SwitchListPreference switchPref) {
                switchListPreferences.add(switchPref);
            } else if (pref instanceof PreferenceGroup subGroup) {
                collectSwitchListPreferences(subGroup);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void populateBluetoothDevicePreference() {
        if (preferenceBluetoothMediaRemoteDevice == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P || getContext() == null) {
            return;
        }
        Context context = getContext();
        List<CharSequence> entries = new ArrayList<>();
        List<CharSequence> values = new ArrayList<>();
        entries.add(context.getString(R.string.text_bluetooth_device_auto));
        values.add(context.getString(R.string.default_preference_switch_bluetooth_media_remote_device));

        List<BluetoothDevice> candidates = BluetoothHidMediaController.getBondedPhoneCandidates(context);
        for (BluetoothDevice device : candidates) {
            String name = null;
            try {
                name = device.getName();
            } catch (SecurityException ignored) {
                // Fall back to address
            }
            String label = (name != null && !name.isEmpty())
                    ? name + " (" + device.getAddress() + ")"
                    : device.getAddress();
            entries.add(label);
            values.add(device.getAddress());
        }

        String currentValue = preferenceBluetoothMediaRemoteDevice.getValue();
        if (currentValue != null && !values.contains(currentValue)) {
            entries.add(currentValue);
            values.add(currentValue);
        }

        preferenceBluetoothMediaRemoteDevice.setEntries(entries.toArray(new CharSequence[0]));
        preferenceBluetoothMediaRemoteDevice.setEntryValues(values.toArray(new CharSequence[0]));
    }

    private void showBluetoothSettingsDialog() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        new AlertDialog.Builder(context)
                .setTitle(R.string.title_preference_switch_bluetooth_media_remote)
                .setMessage(R.string.text_bluetooth_permission)
                .setPositiveButton(R.string.text_bluetooth_permission_open_settings, (dialog, which) -> {
                    Intent intent = new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.getPackageName()));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        startActivity(intent);
                    } catch (ActivityNotFoundException e) {
                        Timber.w(e, "Unable to open application settings for Bluetooth permission");
                    }
                })
                .setNegativeButton(R.string.text_cancel, null)
                .show();
    }
}
