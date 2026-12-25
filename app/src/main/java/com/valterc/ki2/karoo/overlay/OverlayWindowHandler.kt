package com.valterc.ki2.karoo.overlay

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.valterc.ki2.data.preferences.PreferencesView
import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.Ki2ExtensionService
import com.valterc.ki2.karoo.RideHandler
import com.valterc.ki2.karoo.overlay.manager.OverlayManager
import io.hammerhead.karooext.models.ActiveRideProfile
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.SystemNotification
import timber.log.Timber
import java.util.function.Consumer

@SuppressLint("InflateParams")
class OverlayWindowHandler(
    private val service: Ki2ExtensionService,
    extensionContext: Ki2ExtensionContext
) : RideHandler(extensionContext) {
    companion object {
        private const val NOTIFICATION_ID_PERMISSION = "102"
    }

    private var overlayManager: OverlayManager? = null
    private var overlayEnabled = false
    private var inRideApp = false
    private var overlayAllowedInRideProfile = true
    private var preferences: PreferencesView? = null
    private var rideProfileName: String? = null
    private var disposed = false

    private val preferencesListener = Consumer<PreferencesView> { preferences: PreferencesView ->
        this.preferences = preferences
        overlayEnabled = preferences.isOverlayEnabled(service)
        overlayAllowedInRideProfile = preferences.isOverlayAllowedForRideProfile(service, rideProfileName)
        if (overlayEnabled && overlayAllowedInRideProfile) {
            open()
        } else {
            close()
        }
    }

    private val receiverRideAppOpened: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Timber.d("Received Ride App Open")
            inRideApp = true
            open()
        }
    }

    private val receiverScreenOn: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Timber.d("Received Screen On")
            overlayManager?.refreshOverlays()
        }
    }

    init {
        extensionContext.serviceClient.registerPreferencesWeakListener(preferencesListener)
        extensionContext.karooSystem.addConsumer { rideState: RideState ->
            when (rideState) {
                is RideState.Recording, is RideState.Paused -> {
                    inRideApp = true
                    open()
                }
                is RideState.Idle -> {
                    inRideApp = false
                    close()
                }
            }
        }

        extensionContext.karooSystem.addConsumer { activeRideProfile: ActiveRideProfile ->
            Timber.d("Received active ride profile: %s", activeRideProfile.profile.name)
            rideProfileName = activeRideProfile.profile.name
            overlayAllowedInRideProfile = preferences?.isOverlayAllowedForRideProfile(service, rideProfileName) ?: true
            if (overlayAllowedInRideProfile) {
                open()
            } else {
                close()
            }
        }

        ContextCompat.registerReceiver(
            service,
            receiverRideAppOpened,
            IntentFilter("io.hammerhead.intent.action.RIDE_APP_OPENED"),
            ContextCompat.RECEIVER_EXPORTED
        )

        ContextCompat.registerReceiver(
            service,
            receiverScreenOn,
            IntentFilter(Intent.ACTION_SCREEN_ON),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun open() {
        if (disposed || overlayManager != null) {
            return
        }

        if (!overlayEnabled || !inRideApp || !overlayAllowedInRideProfile) {
            return
        }

        if (!Settings.canDrawOverlays(extensionContext.context)) {
            extensionContext.karooSystem.dispatch(SystemNotification(
                NOTIFICATION_ID_PERMISSION,
                "Permission needed for overlay",
                "Enable Ki2 to draw over other apps",
                style = SystemNotification.Style.ERROR,
                actionIntent = Settings.ACTION_MANAGE_OVERLAY_PERMISSION
            ))
            return
        }

        service.setOverlayForegroundActive(true)
        overlayManager = OverlayManager(extensionContext)
    }

    private fun close() {
        overlayManager?.dispose()
        overlayManager = null
        service.setOverlayForegroundActive(false)
    }

    override fun dispose() {
        disposed = true
        extensionContext.serviceClient.unregisterPreferencesWeakListener(preferencesListener)
        try {
            service.unregisterReceiver(receiverRideAppOpened)
        } catch (ignored: IllegalArgumentException) {
            // Already unregistered
        }
        try {
            service.unregisterReceiver(receiverScreenOn)
        } catch (ignored: IllegalArgumentException) {
            // Already unregistered
        }
        close()
    }
}
