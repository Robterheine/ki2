package com.valterc.ki2.views.preference;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.util.AttributeSet;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.ListPreference;

import com.valterc.ki2.R;
import com.valterc.ki2.data.message.AudioAlertMessage;
import com.valterc.ki2.input.InputManager;
import com.valterc.ki2.karoo.extensions.KarooBonusActionDiscovery;
import com.valterc.ki2.services.IKi2Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

import timber.log.Timber;

@SuppressWarnings("unused")
public class SwitchListPreference extends ListPreference {

    @Nullable
    private Supplier<IKi2Service> serviceSupplier;
    private CharSequence[] baseEntries;
    private CharSequence[] baseEntryValues;

    public SwitchListPreference(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SwitchListPreference(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SwitchListPreference(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public SwitchListPreference(@NonNull Context context) {
        super(context);
    }

    public void setServiceSupplier(@Nullable Supplier<IKi2Service> serviceSupplier) {
        this.serviceSupplier = serviceSupplier;
    }

    public void setDiscoveredExtensionActions(@NonNull List<KarooBonusActionDiscovery.DiscoveredExtensionAction> discovered) {
        if (baseEntries == null || baseEntryValues == null) {
            CharSequence[] currentEntries = getEntries();
            CharSequence[] currentValues = getEntryValues();
            if (currentEntries == null || currentValues == null) {
                return;
            }
            baseEntries = Arrays.copyOf(currentEntries, currentEntries.length);
            baseEntryValues = Arrays.copyOf(currentValues, currentValues.length);
        }

        boolean isHoldPreference = false;
        for (CharSequence val : baseEntryValues) {
            if ("hold_short_single_toggle_overlay".contentEquals(val)) {
                isHoldPreference = true;
                break;
            }
        }

        List<CharSequence> entriesList = new ArrayList<>(Arrays.asList(baseEntries));
        List<CharSequence> valuesList = new ArrayList<>(Arrays.asList(baseEntryValues));

        for (KarooBonusActionDiscovery.DiscoveredExtensionAction action : discovered) {
            String value;
            String label;
            if (isHoldPreference) {
                value = (action.isBroadcastAction()
                        ? InputManager.PREFIX_HOLD_EXT_BROADCAST
                        : InputManager.PREFIX_HOLD_BONUS_ACTION) + action.getPayloadValue();
                label = getContext().getString(R.string.text_param_hold_single_action, action.getEntryLabel());
            } else {
                value = (action.isBroadcastAction()
                        ? InputManager.PREFIX_PRESS_EXT_BROADCAST
                        : InputManager.PREFIX_PRESS_BONUS_ACTION) + action.getPayloadValue();
                label = action.getEntryLabel();
            }
            entriesList.add(label);
            valuesList.add(value);
        }

        String savedValue = getValue();
        if (savedValue != null && !valuesList.contains(savedValue) && isDynamicExtensionValue(savedValue)) {
            entriesList.add(formatMissingExtensionLabel(savedValue));
            valuesList.add(savedValue);
        }

        setEntries(entriesList.toArray(new CharSequence[0]));
        setEntryValues(valuesList.toArray(new CharSequence[0]));
    }

    private static boolean isDynamicExtensionValue(@NonNull String value) {
        return value.startsWith(InputManager.PREFIX_PRESS_BONUS_ACTION)
                || value.startsWith(InputManager.PREFIX_HOLD_BONUS_ACTION)
                || value.startsWith(InputManager.PREFIX_PRESS_EXT_BROADCAST)
                || value.startsWith(InputManager.PREFIX_HOLD_EXT_BROADCAST);
    }

    @NonNull
    private String formatMissingExtensionLabel(@NonNull String value) {
        int colon = value.lastIndexOf(':');
        String suffix = (colon >= 0 && colon < value.length() - 1) ? value.substring(colon + 1) : value;
        return getContext().getString(R.string.text_param_extension_action_unavailable, suffix);
    }

    @Override
    public void onAttached() {
        super.onAttached();
        // Ensure any saved dynamic extension action remains selectable/summarized before async discovery completes
        setDiscoveredExtensionActions(Collections.emptyList());
    }

    @Override
    public boolean callChangeListener(Object newValue) {
        boolean accepted = super.callChangeListener(newValue);
        if (accepted && newValue instanceof String value) {
            handleUserSelectedValue(value);
        }
        return accepted;
    }

    private void handleUserSelectedValue(@NonNull String value) {
        if (value.equals("press_toggle_rain_lock")
                || value.equals("press_enable_rain_lock")
                || value.equals("hold_short_single_toggle_rain_lock")
                || value.equals("hold_short_single_enable_rain_lock")) {
            if (!Settings.canDrawOverlays(getContext())) {
                Toast.makeText(getContext(), getContext().getText(R.string.text_overlay_permission), Toast.LENGTH_LONG).show();
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getContext().getPackageName()));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    getContext().startActivity(intent);
                } catch (ActivityNotFoundException e) {
                    Timber.w(e, "Unable to open overlay permission settings");
                }
            }
        }

        IKi2Service service = serviceSupplier != null ? serviceSupplier.get() : null;
        if (service == null) {
            return;
        }

        try {
            switch (value) {
                case "press_single_beep":
                case "hold_short_single_single_beep":
                case "hold_continuous_single_beep":
                    service.sendMessage(new AudioAlertMessage("custom_single_beep", false));
                    break;
                case "press_double_beep":
                case "hold_short_single_double_beep":
                    service.sendMessage(new AudioAlertMessage("custom_double_beep", false));
                    break;
                case "press_bell_old":
                case "hold_short_single_bell_old":
                case "hold_continuous_bell_old":
                    service.sendMessage(new AudioAlertMessage("karoo_bell_old", false));
                    break;
                case "press_bell_new":
                case "hold_short_single_bell_new":
                case "hold_continuous_bell_new":
                    service.sendMessage(new AudioAlertMessage("karoo_bell_new", false));
                    break;
            }
        } catch (Exception e) {
            Timber.w(e, "Unable to send audio preview message");
        }
    }
}
