package com.valterc.ki2.karoo.rainlock;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.valterc.ki2.R;
import com.valterc.ki2.karoo.Ki2ExtensionContext;
import com.valterc.ki2.karoo.Ki2ExtensionService;

import io.hammerhead.karooext.models.InRideAlert;
import io.hammerhead.karooext.models.SystemNotification;
import timber.log.Timber;

public class RainLockHandler {

    private static final String NOTIFICATION_ID_PERMISSION = "ki2-rain-lock-permission";
    private static final String ALERT_ID_RAIN_LOCK = "ki2-rain-lock";

    private static final float BADGE_ALPHA_ACTIVE = 1.0f;
    private static final float BADGE_ALPHA_IDLE = 0.60f;
    private static final long BADGE_DIM_DELAY_MS = 2500L;
    private static final long SLIDER_AUTO_HIDE_DELAY_MS = 3500L;
    private static final float UNLOCK_PROGRESS_THRESHOLD = 0.85f;
    private static final float TOUCH_SLOP_DP = 24f;

    private final Ki2ExtensionContext extensionContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Nullable
    private View overlayRoot;
    @Nullable
    private View badgeView;
    @Nullable
    private FrameLayout sliderTrackView;
    @Nullable
    private View sliderThumbView;

    @Nullable
    private Ki2ExtensionService hostService;
    private boolean locked;
    private int activeSliderPointerId = MotionEvent.INVALID_POINTER_ID;
    private float dragStartX;

    private final Runnable dimBadgeRunnable = () -> {
        if (badgeView != null && locked) {
            badgeView.setAlpha(BADGE_ALPHA_IDLE);
        }
    };

    private final Runnable hideSliderRunnable = this::hideSlider;

    public RainLockHandler(@NonNull Ki2ExtensionContext extensionContext) {
        this.extensionContext = extensionContext;
    }

    public void attachService(@NonNull Ki2ExtensionService service) {
        this.hostService = service;
    }

    public void dispose() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            disableInternal(false);
            hostService = null;
        } else {
            mainHandler.post(() -> {
                disableInternal(false);
                hostService = null;
            });
        }
    }

    public void toggle() {
        mainHandler.post(() -> {
            if (locked) {
                disableInternal(true);
            } else {
                enableInternal(true);
            }
        });
    }

    public void enable(boolean notifyUser) {
        mainHandler.post(() -> enableInternal(notifyUser));
    }

    private void enableInternal(boolean notifyUser) {
        if (locked) {
            pulseBadge();
            return;
        }

        Context context = extensionContext.getContext();
        if (!Settings.canDrawOverlays(context)) {
            notifyMissingOverlayPermission(context);
            return;
        }

        WindowManager windowManager = context.getSystemService(WindowManager.class);
        if (windowManager == null) {
            return;
        }

        if (!attachOverlayView(context, windowManager)) {
            return;
        }

        Ki2ExtensionService service = hostService;
        if (service != null) {
            service.setRainLockForegroundActive(true);
        }
        locked = true;
        pulseBadge();

        if (notifyUser) {
            extensionContext.getAudioManager().playSingleBeep(false);
            dispatchRainLockAlert(R.string.text_rain_lock_enabled);
        }
    }

    public void disable(boolean notifyUser) {
        mainHandler.post(() -> disableInternal(notifyUser));
    }

    private void disableInternal(boolean notifyUser) {
        mainHandler.removeCallbacks(dimBadgeRunnable);
        mainHandler.removeCallbacks(hideSliderRunnable);
        activeSliderPointerId = MotionEvent.INVALID_POINTER_ID;

        boolean wasLocked = locked;
        locked = false;

        detachOverlayView();

        Ki2ExtensionService service = hostService;
        if (service != null) {
            service.setRainLockForegroundActive(false);
        }

        if (wasLocked && notifyUser) {
            extensionContext.getAudioManager().playDoubleBeep(false);
            dispatchRainLockAlert(R.string.text_rain_lock_disabled);
        }
    }

    @SuppressLint({"InflateParams", "ClickableViewAccessibility"})
    private boolean attachOverlayView(@NonNull Context context, @NonNull WindowManager windowManager) {
        if (overlayRoot != null) {
            return true;
        }

        View root = LayoutInflater.from(context).inflate(R.layout.view_rain_lock_overlay, null);
        View badge = root.findViewById(R.id.linearlayout_rain_lock_badge);
        FrameLayout sliderTrack = root.findViewById(R.id.framelayout_rain_lock_slider_track);
        View sliderThumb = root.findViewById(R.id.framelayout_rain_lock_slider_thumb);

        // Route all pointers through the root view so a raindrop holding pointer 0 cannot starve
        // multi-touch taps on the unlock pill or drags on the unlock slider.
        float touchSlopPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                TOUCH_SLOP_DP,
                context.getResources().getDisplayMetrics()
        );
        root.setOnTouchListener((v, event) -> handleRootTouch(badge, sliderTrack, sliderThumb, event, touchSlopPx));

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        try {
            windowManager.addView(root, params);
            this.overlayRoot = root;
            this.badgeView = badge;
            this.sliderTrackView = sliderTrack;
            this.sliderThumbView = sliderThumb;
            return true;
        } catch (Exception e) {
            Timber.e(e, "Unable to attach Rain Lock overlay");
            return false;
        }
    }

    private void detachOverlayView() {
        View root = overlayRoot;
        overlayRoot = null;
        badgeView = null;
        sliderTrackView = null;
        sliderThumbView = null;

        if (root != null) {
            WindowManager windowManager = extensionContext.getContext().getSystemService(WindowManager.class);
            if (windowManager != null) {
                try {
                    windowManager.removeView(root);
                } catch (Exception e) {
                    Timber.w(e, "Unable to remove Rain Lock overlay");
                }
            }
        }
    }

    private boolean handleRootTouch(
            @NonNull View badge,
            @NonNull FrameLayout sliderTrack,
            @NonNull View sliderThumb,
            @NonNull MotionEvent event,
            float touchSlopPx) {
        int action = event.getActionMasked();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int actionIndex = event.getActionIndex();
                float x = event.getX(actionIndex);
                float y = event.getY(actionIndex);
                int pointerId = event.getPointerId(actionIndex);

                if (sliderTrack.getVisibility() == View.VISIBLE
                        && activeSliderPointerId == MotionEvent.INVALID_POINTER_ID
                        && isPointOnSliderThumb(sliderTrack, sliderThumb, x, y, touchSlopPx)) {
                    activeSliderPointerId = pointerId;
                    dragStartX = x;
                    mainHandler.removeCallbacks(hideSliderRunnable);
                    pulseBadge();
                    return true;
                }

                if (isPointInView(badge, x, y, touchSlopPx * 0.5f)) {
                    pulseBadge();
                    showSlider();
                    return true;
                }

                pulseBadge();
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (activeSliderPointerId == MotionEvent.INVALID_POINTER_ID) {
                    return true;
                }
                int pointerIndex = event.findPointerIndex(activeSliderPointerId);
                if (pointerIndex < 0) {
                    return true;
                }
                int maxSlide = sliderTrack.getWidth()
                        - sliderTrack.getPaddingLeft()
                        - sliderTrack.getPaddingRight()
                        - sliderThumb.getWidth();
                if (maxSlide <= 0) {
                    return true;
                }

                float deltaX = Math.max(0f, Math.min(maxSlide, event.getX(pointerIndex) - dragStartX));
                sliderThumb.setTranslationX(deltaX);
                if (deltaX >= maxSlide * UNLOCK_PROGRESS_THRESHOLD) {
                    activeSliderPointerId = MotionEvent.INVALID_POINTER_ID;
                    sliderThumb.setTranslationX(0f);
                    disable(true);
                }
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                int actionIndex = event.getActionIndex();
                if (event.getPointerId(actionIndex) == activeSliderPointerId) {
                    activeSliderPointerId = MotionEvent.INVALID_POINTER_ID;
                    sliderThumb.setTranslationX(0f);
                    scheduleHideSlider();
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (activeSliderPointerId != MotionEvent.INVALID_POINTER_ID) {
                    activeSliderPointerId = MotionEvent.INVALID_POINTER_ID;
                    sliderThumb.setTranslationX(0f);
                    scheduleHideSlider();
                }
                return true;

            default:
                return true;
        }
    }

    private static boolean isPointInView(@NonNull View child, float rootX, float rootY, float slopPx) {
        if (child.getVisibility() != View.VISIBLE) {
            return false;
        }
        Rect rect = new Rect();
        child.getHitRect(rect);
        return rootX >= rect.left - slopPx
                && rootX <= rect.right + slopPx
                && rootY >= rect.top - slopPx
                && rootY <= rect.bottom + slopPx;
    }

    private static boolean isPointOnSliderThumb(
            @NonNull FrameLayout sliderTrack,
            @NonNull View sliderThumb,
            float rootX,
            float rootY,
            float slopPx) {
        if (!isPointInView(sliderTrack, rootX, rootY, slopPx)) {
            return false;
        }
        float localX = rootX - sliderTrack.getLeft();
        return localX <= sliderThumb.getRight() + slopPx;
    }

    private void pulseBadge() {
        if (badgeView != null) {
            badgeView.setAlpha(BADGE_ALPHA_ACTIVE);
            mainHandler.removeCallbacks(dimBadgeRunnable);
            mainHandler.postDelayed(dimBadgeRunnable, BADGE_DIM_DELAY_MS);
        }
    }

    private void showSlider() {
        if (sliderTrackView != null && sliderThumbView != null) {
            sliderThumbView.setTranslationX(0f);
            sliderTrackView.setVisibility(View.VISIBLE);
            scheduleHideSlider();
        }
    }

    private void scheduleHideSlider() {
        mainHandler.removeCallbacks(hideSliderRunnable);
        mainHandler.postDelayed(hideSliderRunnable, SLIDER_AUTO_HIDE_DELAY_MS);
    }

    private void hideSlider() {
        activeSliderPointerId = MotionEvent.INVALID_POINTER_ID;
        if (sliderThumbView != null) {
            sliderThumbView.setTranslationX(0f);
        }
        if (sliderTrackView != null) {
            sliderTrackView.setVisibility(View.GONE);
        }
    }

    private void dispatchRainLockAlert(int detailResId) {
        Context context = extensionContext.getContext();
        extensionContext.getKarooSystem().dispatch(
                new InRideAlert(
                        ALERT_ID_RAIN_LOCK,
                        R.drawable.ic_lock,
                        context.getString(R.string.text_rain_lock),
                        context.getString(detailResId),
                        2500L,
                        R.color.ki2_surface,
                        R.color.ki2_text_primary
                )
        );
    }

    private void notifyMissingOverlayPermission(@NonNull Context context) {
        extensionContext.getKarooSystem().dispatch(
                new SystemNotification(
                        NOTIFICATION_ID_PERMISSION,
                        context.getString(R.string.text_rain_lock_permission_needed),
                        null,
                        context.getString(R.string.text_rain_lock),
                        SystemNotification.Style.ERROR,
                        null,
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION
                )
        );
        dispatchRainLockAlert(R.string.text_rain_lock_permission_needed);
    }
}
