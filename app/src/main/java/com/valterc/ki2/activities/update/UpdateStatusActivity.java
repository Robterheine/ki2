package com.valterc.ki2.activities.update;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.valterc.ki2.BuildConfig;
import com.valterc.ki2.R;
import com.valterc.ki2.data.update.UpdateStateStore;

import java.lang.ref.WeakReference;

import timber.log.Timber;

/**
 * Non-exported translucent activity that receives PackageInstaller session status callbacks.
 * Kept separate from exported {@link UpdateActivity} so third-party apps cannot forge installer
 * callbacks or trigger arbitrary Activity launches.
 */
public class UpdateStatusActivity extends Activity {

    public static final String ACTION_UPDATE_STATUS = BuildConfig.APPLICATION_ID + ".action.update.UPDATE_STATUS";

    public interface Listener {
        void onPendingUserAction(int sessionId);

        void onError(int sessionId, @Nullable String message);
    }

    private static final Object SESSION_LOCK = new Object();
    private static int activeSessionId = PackageInstaller.SessionInfo.INVALID_ID;
    private static WeakReference<Listener> activeListener = new WeakReference<>(null);

    public static void registerActiveSession(int sessionId, @NonNull Listener listener) {
        synchronized (SESSION_LOCK) {
            activeSessionId = sessionId;
            activeListener = new WeakReference<>(listener);
        }
    }

    public static void clearActiveSession(int sessionId) {
        synchronized (SESSION_LOCK) {
            if (activeSessionId == sessionId) {
                activeSessionId = PackageInstaller.SessionInfo.INVALID_ID;
                activeListener = new WeakReference<>(null);
            }
        }
    }

    public static void clearListener(@NonNull Listener listener) {
        synchronized (SESSION_LOCK) {
            if (activeListener.get() == listener) {
                activeListener = new WeakReference<>(null);
            }
        }
    }

    static boolean isSystemAppFlags(int applicationFlags) {
        return (applicationFlags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        handleStatusIntent(getIntent());
        finish();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleStatusIntent(intent);
        finish();
    }

    private void handleStatusIntent(@Nullable Intent intent) {
        if (intent == null || !ACTION_UPDATE_STATUS.equals(intent.getAction())) {
            Timber.w("Ignored unexpected intent in UpdateStatusActivity");
            return;
        }

        Bundle extras = intent.getExtras();
        if (extras == null) {
            Timber.w("Ignored update status intent with null extras");
            return;
        }

        int sessionId = extras.getInt(PackageInstaller.EXTRA_SESSION_ID, PackageInstaller.SessionInfo.INVALID_ID);
        Listener listener;
        synchronized (SESSION_LOCK) {
            if (sessionId == PackageInstaller.SessionInfo.INVALID_ID || sessionId != activeSessionId) {
                Timber.w("Ignored update status for unexpected session %d (active=%d)", sessionId, activeSessionId);
                return;
            }
            listener = activeListener.get();
        }

        int status = extras.getInt(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String message = extras.getString(PackageInstaller.EXTRA_STATUS_MESSAGE);

        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION:
                Timber.i("Update pending user action for session %d", sessionId);
                Intent confirmIntent = getConfirmIntent(extras);
                if (confirmIntent == null) {
                    Timber.e("Missing confirmation intent for session %d", sessionId);
                    dispatchError(sessionId, getString(R.string.text_update_error_permissions));
                    return;
                }

                Intent safeConfirmIntent = new Intent(confirmIntent);
                safeConfirmIntent.removeFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);

                if (!resolvesToSystemActivity(safeConfirmIntent)) {
                    Timber.e("Rejected non-system installer confirmation intent for session %d", sessionId);
                    dispatchError(sessionId, getString(R.string.text_update_error_permissions));
                    return;
                }

                if (listener != null) {
                    listener.onPendingUserAction(sessionId);
                }

                try {
                    startActivity(safeConfirmIntent);
                } catch (Exception e) {
                    Timber.e(e, "Unable to launch package installer confirmation");
                    dispatchError(sessionId, e.getMessage());
                }
                break;

            case PackageInstaller.STATUS_SUCCESS:
                Timber.d("Install successful for session %d", sessionId);
                clearActiveSession(sessionId);
                break;

            default:
                Timber.e("Install error for session %d: %d, %s", sessionId, status, message);
                dispatchError(sessionId, message);
                break;
        }
    }

    @Nullable
    @SuppressWarnings("deprecation")
    private static Intent getConfirmIntent(@NonNull Bundle extras) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return extras.getParcelable(Intent.EXTRA_INTENT, Intent.class);
        }
        return extras.getParcelable(Intent.EXTRA_INTENT);
    }

    @SuppressWarnings("deprecation")
    private boolean resolvesToSystemActivity(@NonNull Intent intent) {
        PackageManager pm = getPackageManager();
        ResolveInfo resolved;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            resolved = pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_SYSTEM_ONLY));
        } else {
            resolved = pm.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY);
        }
        return resolved != null
                && resolved.activityInfo != null
                && resolved.activityInfo.applicationInfo != null
                && isSystemAppFlags(resolved.activityInfo.applicationInfo.flags);
    }

    private void dispatchError(int sessionId, @Nullable String message) {
        UpdateStateStore.updateFailed(getApplicationContext());
        Listener listener;
        synchronized (SESSION_LOCK) {
            listener = activeListener.get();
            if (activeSessionId == sessionId) {
                activeSessionId = PackageInstaller.SessionInfo.INVALID_ID;
                activeListener = new WeakReference<>(null);
            }
        }
        if (listener != null) {
            listener.onError(sessionId, message != null ? message : getString(R.string.text_update_error_permissions));
        }
    }
}
