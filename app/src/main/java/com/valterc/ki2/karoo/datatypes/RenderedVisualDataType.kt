package com.valterc.ki2.karoo.datatypes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import com.valterc.ki2.R
import com.valterc.ki2.karoo.Ki2ExtensionContext
import com.valterc.ki2.karoo.views.Ki2ExtensionView
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.ShowCustomStreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig
import timber.log.Timber

@Suppress("unused")
open class RenderedVisualDataType(
    dataTypeId: String,
    private val extensionContext: Ki2ExtensionContext,
    private val extensionViewProvider: (Ki2ExtensionContext, ViewConfig) -> Ki2ExtensionView
) : DataTypeImpl(extensionContext.extension, dataTypeId) {

    constructor(
        dataTypeId: String,
        extensionContext: Ki2ExtensionContext,
        extensionViewProvider: (Ki2ExtensionContext) -> Ki2ExtensionView
    ) : this(dataTypeId, extensionContext, { context, _ -> extensionViewProvider(context) })

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        if (config.viewSize.first <= 0 || config.viewSize.second <= 0) {
            Timber.w("Ignoring startView with non-positive viewSize: %s", config.viewSize)
            return
        }

        val throttledEmitter = ThrottledViewEmitter(emitter)
        val extensionView = extensionViewProvider(extensionContext, config)
        val view = extensionView.createView(config)

        val bitmap = createBitmap(config.viewSize.first, config.viewSize.second)
        val canvas = Canvas(bitmap)
        var disposed = false

        throttledEmitter.onNext(UpdateGraphicConfig(showHeader = false))
        throttledEmitter.onNext(ShowCustomStreamState(message = "", color = null))

        fun emitSnapshot() {
            if (disposed || bitmap.isRecycled) {
                return
            }
            renderView(bitmap, view, config, canvas)
            val snapshot = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return
            val remoteViews = RemoteViews(context.packageName, R.layout.remote_view_image)
            remoteViews.setImageViewBitmap(R.id.imageView_remote, snapshot)
            throttledEmitter.updateView(remoteViews)
        }

        emitSnapshot()
        extensionView.setViewUpdateListener { emitSnapshot() }

        throttledEmitter.setCancellable {
            disposed = true
            extensionView.dispose()
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun renderView(
        bitmap: Bitmap,
        view: View,
        config: ViewConfig,
        canvas: Canvas
    ) {
        bitmap.eraseColor(Color.TRANSPARENT)
        view.forceLayout()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(
                config.viewSize.first,
                View.MeasureSpec.EXACTLY
            ),
            View.MeasureSpec.makeMeasureSpec(
                config.viewSize.second,
                View.MeasureSpec.EXACTLY
            )
        )
        view.layout(view.left, view.top, view.right, view.bottom)
        view.draw(canvas)
    }

}
