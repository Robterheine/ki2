package com.valterc.ki2.karoo.datatypes.text

import android.content.Context
import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import com.valterc.ki2.data.connection.ConnectionInfo
import com.valterc.ki2.data.device.DeviceId
import com.valterc.ki2.data.preferences.device.DevicePreferencesView
import com.valterc.ki2.data.shifting.ShiftingInfo
import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.datatypes.ThrottledViewEmitter
import com.valterc.ki2.karoo.datatypes.views.NotAvailable
import com.valterc.ki2.karoo.datatypes.views.TextView
import com.valterc.ki2.karoo.datatypes.views.Waiting
import com.valterc.ki2.karoo.shifting.ShiftingGearingHelper
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.ShowCustomStreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.function.BiConsumer

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
abstract class BaseGearingTextDataType(
    private val extensionContext: Ki2ExtensionContext,
    dataTypeId: String
) : DataTypeImpl(extensionContext.extension, dataTypeId) {

    private data class ViewState(
        val connectionInfo: ConnectionInfo? = null,
        val devicePreferences: DevicePreferencesView? = null,
        val shiftingInfo: ShiftingInfo? = null
    )

    protected abstract fun formatText(gearingHelper: ShiftingGearingHelper): String

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val throttledEmitter = ThrottledViewEmitter(emitter)
        val glance = GlanceRemoteViews()
        val state = MutableStateFlow(ViewState())
        val gearingHelper = ShiftingGearingHelper(extensionContext.context)

        throttledEmitter.onNext(UpdateGraphicConfig(showHeader = true))
        throttledEmitter.onNext(ShowCustomStreamState(message = "", color = null))

        val connectionInfoListener =
            BiConsumer<DeviceId, ConnectionInfo> { _: DeviceId, connectionInfo: ConnectionInfo ->
                state.update { it.copy(connectionInfo = connectionInfo) }
            }

        val devicePreferencesConsumer =
            BiConsumer<DeviceId, DevicePreferencesView> { _: DeviceId, devicePreferences: DevicePreferencesView ->
                state.update { it.copy(devicePreferences = devicePreferences) }
            }

        val shiftingInfoConsumer =
            BiConsumer<DeviceId, ShiftingInfo> { _: DeviceId, shiftingInfo: ShiftingInfo ->
                state.update { it.copy(shiftingInfo = shiftingInfo) }
            }

        val job = CoroutineScope(Dispatchers.IO).launch {
            state.collectLatest { current ->
                current.devicePreferences?.let { gearingHelper.setDevicePreferences(it) }
                current.shiftingInfo?.let { gearingHelper.setShiftingInfo(it) }

                val compositionResult =
                    if (current.connectionInfo?.isConnected == true && gearingHelper.hasValidGearingInfo()) {
                        val formatted = formatText(gearingHelper)
                        glance.compose(context, DpSize.Unspecified) {
                            TextView(
                                formatted,
                                dataAlignment = config.alignment,
                                fontSize = config.textSize
                            )
                        }
                    } else if (current.connectionInfo?.isClosed == true) {
                        glance.compose(context, DpSize.Unspecified) {
                            NotAvailable(dataAlignment = config.alignment)
                        }
                    } else {
                        glance.compose(context, DpSize.Unspecified) {
                            Waiting(dataAlignment = config.alignment)
                        }
                    }

                throttledEmitter.updateView(compositionResult.remoteViews)
            }
        }

        extensionContext.serviceClient.registerConnectionInfoWeakListener(connectionInfoListener)
        extensionContext.serviceClient.registerDevicePreferencesWeakListener(devicePreferencesConsumer)
        extensionContext.serviceClient.registerShiftingInfoWeakListener(shiftingInfoConsumer)

        throttledEmitter.setCancellable {
            job.cancel()
            extensionContext.serviceClient.unregisterConnectionInfoWeakListener(connectionInfoListener)
            extensionContext.serviceClient.unregisterDevicePreferencesWeakListener(devicePreferencesConsumer)
            extensionContext.serviceClient.unregisterShiftingInfoWeakListener(shiftingInfoConsumer)
        }
    }
}
