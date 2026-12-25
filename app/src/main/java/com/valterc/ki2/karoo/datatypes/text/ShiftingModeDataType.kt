package com.valterc.ki2.karoo.datatypes.text

import android.content.Context
import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.appwidget.action.actionSendBroadcast
import com.valterc.ki2.data.connection.ConnectionInfo
import com.valterc.ki2.data.device.DeviceId
import com.valterc.ki2.data.shifting.ShiftingInfo
import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.datatypes.ThrottledViewEmitter
import com.valterc.ki2.karoo.datatypes.views.NotAvailable
import com.valterc.ki2.karoo.datatypes.views.TextView
import com.valterc.ki2.karoo.datatypes.views.Waiting
import com.valterc.ki2.receivers.ChangeShiftModeReceiver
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
class ShiftingModeDataType(private val extensionContext: Ki2ExtensionContext) :
    DataTypeImpl(extensionContext.extension, "DATATYPE_SHIFTING_MODE") {

    private data class ViewState(
        val deviceId: DeviceId? = null,
        val connectionInfo: ConnectionInfo? = null,
        val shiftingInfo: ShiftingInfo? = null
    )

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val throttledEmitter = ThrottledViewEmitter(emitter)
        val glance = GlanceRemoteViews()
        val state = MutableStateFlow(ViewState())

        throttledEmitter.onNext(UpdateGraphicConfig(showHeader = true))
        throttledEmitter.onNext(ShowCustomStreamState(message = "", color = null))

        val connectionInfoListener =
            BiConsumer<DeviceId, ConnectionInfo> { deviceId: DeviceId, connectionInfo: ConnectionInfo ->
                state.update { it.copy(deviceId = deviceId, connectionInfo = connectionInfo) }
            }

        val shiftingInfoConsumer =
            BiConsumer<DeviceId, ShiftingInfo> { _: DeviceId, shiftingInfo: ShiftingInfo ->
                state.update { it.copy(shiftingInfo = shiftingInfo) }
            }

        val job = CoroutineScope(Dispatchers.IO).launch {
            state.collectLatest { current ->
                val shiftingInfo = current.shiftingInfo
                val deviceId = current.deviceId

                val compositionResult =
                    if (deviceId != null && current.connectionInfo?.isConnected == true && shiftingInfo != null) {
                        glance.compose(context, DpSize.Unspecified) {
                            TextView(
                                shiftingInfo.shiftingMode.mode,
                                config.alignment,
                                config.textSize,
                                actionSendBroadcast(ChangeShiftModeReceiver.getIntent(context, deviceId))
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
        extensionContext.serviceClient.registerShiftingInfoWeakListener(shiftingInfoConsumer)

        throttledEmitter.setCancellable {
            job.cancel()
            extensionContext.serviceClient.unregisterConnectionInfoWeakListener(connectionInfoListener)
            extensionContext.serviceClient.unregisterShiftingInfoWeakListener(shiftingInfoConsumer)
        }
    }
}
