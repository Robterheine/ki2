package com.valterc.ki2.fragments.update;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageInstaller;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.valterc.ki2.BuildConfig;
import com.valterc.ki2.R;
import com.valterc.ki2.activities.update.UpdateStatusActivity;
import com.valterc.ki2.data.update.DownloadedPackageInfo;
import com.valterc.ki2.data.update.OngoingUpdateStateInfo;
import com.valterc.ki2.data.update.ReleaseInfo;
import com.valterc.ki2.data.update.UpdateStateStore;
import com.valterc.ki2.update.DownloadPackageTask;
import com.valterc.ki2.update.GetLatestReleaseInfoTask;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import timber.log.Timber;

public class UpdateViewModel extends ViewModel {

    private static final int TIME_MS_WAIT_BEFORE_UPDATE = 4000;
    private static final String INSTALL_SESSION_ENTRY_NAME = "ki2-update.apk";

    private final MutableLiveData<ReleaseInfo> releaseInfo;
    private final MutableLiveData<UpdateStatus> updateStatus;
    private final MutableLiveData<String> errorMessage;
    private final MutableLiveData<Float> updateProgress;
    private final MutableLiveData<OngoingUpdateStateInfo> updateState;

    private final ExecutorService executor;

    private volatile boolean cancelUpdate;

    private final UpdateStatusActivity.Listener installStatusListener = new UpdateStatusActivity.Listener() {
        @Override
        public void onPendingUserAction(int sessionId) {
            updateStatus.postValue(UpdateStatus.UPDATING_USER_ACTION);
        }

        @Override
        public void onError(int sessionId, @Nullable String message) {
            errorMessage.postValue(message);
            updateStatus.postValue(UpdateStatus.ERROR);
        }
    };

    public UpdateViewModel() {
        releaseInfo = new MutableLiveData<>();
        updateStatus = new MutableLiveData<>(UpdateStatus.START);
        errorMessage = new MutableLiveData<>();
        updateProgress = new MutableLiveData<>();
        updateState = new MutableLiveData<>();

        executor = Executors.newSingleThreadExecutor();
    }

    public LiveData<ReleaseInfo> getReleaseInfo() {
        return releaseInfo;
    }

    public void setReleaseInfo(ReleaseInfo releaseInfo) {
        this.releaseInfo.postValue(releaseInfo);

        if (releaseInfo == null) {
            this.updateStatus.postValue(UpdateStatus.START);
        } else if (releaseInfo.isUpdateFrom(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)) {
            this.updateStatus.postValue(UpdateStatus.UPDATE_AVAILABLE);
        } else {
            this.updateStatus.postValue(UpdateStatus.NO_UPDATE_AVAILABLE);
        }
    }

    public LiveData<UpdateStatus> getUpdateStatus() {
        return updateStatus;
    }

    public void setUpdateState(OngoingUpdateStateInfo ongoingUpdateStateInfo) {
        this.updateState.postValue(ongoingUpdateStateInfo);

        if (ongoingUpdateStateInfo != null) {
            this.updateStatus.postValue(UpdateStatus.UPDATE_COMPLETE);
        }
    }

    public LiveData<String> getErrorMessage() {
        return errorMessage;
    }

    public LiveData<Float> getUpdateProgress() {
        return updateProgress;
    }

    public void checkForUpdates(@NonNull Context context) {
        updateStatus.postValue(UpdateStatus.CHECKING_FOR_UPDATE);
        boolean previewUpdatesEnabled = UpdateStateStore.isPreviewUpdatesEnabled(context);
        executor.submit(() -> {
            try {
                ReleaseInfo releaseInfo = new GetLatestReleaseInfoTask(previewUpdatesEnabled).call();
                setReleaseInfo(releaseInfo);
            } catch (Exception e) {
                errorMessage.postValue(e.getMessage());
                updateStatus.postValue(UpdateStatus.ERROR);
            }
        });
    }

    public void performUpdate(@NonNull Activity context) {
        updateProgress.postValue(0f);
        updateStatus.postValue(UpdateStatus.UPDATING);
        cancelUpdate = false;

        Context appContext = context.getApplicationContext();
        ReleaseInfo currentReleaseInfo = this.releaseInfo.getValue();
        executor.submit(() -> {
            try {
                Thread.sleep(TIME_MS_WAIT_BEFORE_UPDATE);
                if (cancelUpdate) {
                    updateStatus.postValue(UpdateStatus.START);
                    return;
                }
                DownloadedPackageInfo downloadedPackageInfo = new DownloadPackageTask(appContext, currentReleaseInfo, updateProgress::postValue).call();
                install(appContext, downloadedPackageInfo);
            } catch (Exception e) {
                errorMessage.postValue(e.getMessage());
                updateStatus.postValue(UpdateStatus.ERROR);
            }
        });
    }

    public void cancelUpdate() {
        cancelUpdate = true;
    }

    public void updateFailUserRejectedPermissions(Context context) {
        Timber.e("Install error, user rejected permissions");
        errorMessage.postValue(context.getString(R.string.text_update_error_permissions));
        updateStatus.postValue(UpdateStatus.ERROR);
        UpdateStateStore.updateFailed(context);
    }

    private void install(@NonNull Context context, @NonNull DownloadedPackageInfo downloadedPackageInfo) throws IOException {
        PackageInstaller packageInstaller = context.getPackageManager().getPackageInstaller();

        PackageInstaller.SessionParams sessionParams = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sessionParams.setAppPackageName(BuildConfig.APPLICATION_ID);

        int sessionId = packageInstaller.createSession(sessionParams);
        PackageInstaller.Session session = packageInstaller.openSession(sessionId);

        try {
            try (OutputStream outputStream = session.openWrite(INSTALL_SESSION_ENTRY_NAME, 0, -1);
                 InputStream inputStream = new FileInputStream(downloadedPackageInfo.getPackagePath())) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, read);
                }
                session.fsync(outputStream);
            }

            Files.deleteIfExists(Paths.get(downloadedPackageInfo.getPackagePath()));

            Intent intent = new Intent(context, UpdateStatusActivity.class);
            intent.setAction(UpdateStatusActivity.ACTION_UPDATE_STATUS);
            intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                pendingIntentFlags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pendingIntent = PendingIntent.getActivity(context,
                    sessionId,
                    intent,
                    pendingIntentFlags);
            IntentSender statusReceiver = pendingIntent.getIntentSender();

            if (cancelUpdate) {
                Timber.i("Update cancelled");
                session.abandon();
                updateStatus.postValue(UpdateStatus.START);
                return;
            }

            UpdateStatusActivity.registerActiveSession(sessionId, installStatusListener);
            UpdateStateStore.willUpdate(context, BuildConfig.VERSION_NAME, downloadedPackageInfo.getReleaseInfo().getName());
            session.commit(statusReceiver);
        } catch (Exception e) {
            Timber.e(e, "Unable to install update");

            UpdateStatusActivity.clearActiveSession(sessionId);
            errorMessage.postValue(e.getMessage());
            updateStatus.postValue(UpdateStatus.ERROR);
            UpdateStateStore.updateFailed(context);

            session.abandon();
        } finally {
            session.close();
        }
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        cancelUpdate = true;
        UpdateStatusActivity.clearListener(installStatusListener);
        executor.shutdownNow();
    }

}