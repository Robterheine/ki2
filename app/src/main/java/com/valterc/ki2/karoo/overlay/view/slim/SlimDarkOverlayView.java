package com.valterc.ki2.karoo.overlay.view.slim;

import android.content.Context;
import android.view.View;

import com.valterc.ki2.R;
import com.valterc.ki2.data.preferences.PreferencesView;

public class SlimDarkOverlayView extends SlimOverlayView {

    public SlimDarkOverlayView(Context context, PreferencesView preferences, View view) {
        super(ki2Context, preferences, view);

        getViewHolder().getOverlayView().setBackgroundColor(getContext().getColor(R.color.white_100));
        getViewHolder().getSlimGearsView().setGearColor(getContext().getColor(R.color.black));
    }

}
