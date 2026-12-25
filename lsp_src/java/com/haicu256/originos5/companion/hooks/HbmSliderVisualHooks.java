package com.haicu256.originos5.companion.hooks;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.AbsSeekBar;
import android.widget.SeekBar;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Highlights the HBM boost region (85%..100% in slider_85_100 mode, or >=98% in slider_max mode)
 * directly on the native OriginOS 5 Control Center brightness slider (VivoQsSeekBar) and
 * classic Notification Shade ToggleSeekBar.
 *
 * Only draws when force_hbm_boost=1 and opt_hbm_mode is a slider mode; zero visual change
 * when OFF or in always_on mode. Never touches volume sliders.
 */
public final class HbmSliderVisualHooks {
    public static final String CLS_QS_SEEKBAR =
            "com.vivo.systemuiplugin.systemui.qs.ui.VivoQsSeekBar";

    private static final String KEY_HBM = "force_hbm_boost";
    private static final String OPT_HBM_MODE = "hbm_mode";
    private static final String MODE_SLIDER_85_100 = "slider_85_100";
    private static final String MODE_SLIDER_MAX = "slider_max";

    // Distinct warm solar-amber palette: clearly bolder/deeper than the white SDR progress fill
    // and immediately visible over the frosted Control Center track in both Light & Dark modes.
    private static final int COLOR_HBM_TRACK_TINT = 0x48FF9500; // unfilled 85..100% zone tint
    private static final int COLOR_HBM_FILL_BOLD  = 0xEBFF8800; // filled 85..100% bold accent
    private static final int COLOR_HBM_DIVIDER    = 0xDCFF9500; // crisp threshold marker at 85%

    private static volatile Field sVerticalF;
    private static volatile Field sCurProgF;
    private static volatile Field sMaxProgF;
    private static volatile Field sMinProgF;
    private static volatile Field sHostF;
    private static volatile boolean sFieldsBound = false;
    private static volatile boolean sCfgObserverRegistered = false;
    private static volatile WeakReference<View> sLastSliderRef = new WeakReference<View>(null);

    private static final Paint sTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint sFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint sDividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF sTmpRect = new RectF();
    private static final Path sTmpClip = new Path();

    static {
        sTrackPaint.setStyle(Paint.Style.FILL);
        sTrackPaint.setColor(COLOR_HBM_TRACK_TINT);
        sFillPaint.setStyle(Paint.Style.FILL);
        sFillPaint.setColor(COLOR_HBM_FILL_BOLD);
        sDividerPaint.setStyle(Paint.Style.STROKE);
        sDividerPaint.setColor(COLOR_HBM_DIVIDER);
    }

    private HbmSliderVisualHooks() {}

    public static int initSystemUi(ClassLoader cl) {
        int count = 0;
        try {
            Method m = AbsSeekBar.class.getDeclaredMethod("onDraw", Canvas.class);
            XposedBridge.hookMethod(m, new ClassicToggleSeekBarDrawHook());
            count++;
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP HbmSlider AbsSeekBar#onDraw: " + t);
        }
        return count;
    }

    public static int hookQsSeekBarClass(Class<?> cls) {
        if (cls == null) return 0;
        bindFields(cls);
        try {
            Method m = cls.getDeclaredMethod("onDraw", Canvas.class);
            XposedBridge.hookMethod(m, new QsSeekBarDrawHook());
            return 1;
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR HbmSlider VivoQsSeekBar#onDraw: " + t);
            return 0;
        }
    }

    private static void bindFields(Class<?> cls) {
        if (sFieldsBound) return;
        sVerticalF = MultiAudioHooks.findField(cls, "mVertical");
        sCurProgF = MultiAudioHooks.findField(cls, "mCurrentProgress");
        sMaxProgF = MultiAudioHooks.findField(cls, "mMaxProgress");
        sMinProgF = MultiAudioHooks.findField(cls, "mMinProgress");
        sHostF = MultiAudioHooks.findField(cls, "mHost");
        sFieldsBound = true;
    }

    /** Returns HBM start threshold fraction (0.85f or 0.98f), or -1f if visual zone should be hidden. */
    private static float getActiveThreshold() {
        if (!ConfigStore.isEnabled(KEY_HBM, false)) return -1f;
        String mode = ConfigStore.getString(OPT_HBM_MODE, MODE_SLIDER_85_100);
        if (MODE_SLIDER_MAX.equals(mode)) return 0.98f;
        if (MODE_SLIDER_85_100.equals(mode)) return 0.85f;
        return -1f;
    }

    private static boolean isBrightnessQsSeekBar(Object view) {
        if (view == null) return false;
        String cn = view.getClass().getName();
        if (cn.contains("Brightness")) return true;
        if (cn.contains("Volume")) return false;
        Field hf = sHostF;
        if (hf != null) {
            try {
                Object host = hf.get(view);
                if (host != null && host.getClass().getName().contains("Brightness")) {
                    return true;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private static void drawZone(
            Canvas canvas,
            float left,
            float top,
            float right,
            float bottom,
            float frac,
            float threshold,
            boolean vertical,
            boolean rtl,
            float density) {
        float w = right - left;
        float h = bottom - top;
        if (w <= 0f || h <= 0f) return;
        if (frac < 0f) frac = 0f;
        if (frac > 1f) frac = 1f;

        float strokePx = Math.max(1.5f, 1.5f * density);
        sDividerPaint.setStrokeWidth(strokePx);

        if (vertical) {
            // 0% at bottom, 100% at top
            float yThresh = top + h * (1.0f - threshold);
            float yFill = top + h * (1.0f - frac);
            float unfilledBottom = (frac > threshold) ? Math.max(top, yFill) : yThresh;
            if (unfilledBottom > top) {
                canvas.drawRect(left, top, right, unfilledBottom, sTrackPaint);
            }
            if (frac > threshold && yThresh > yFill) {
                canvas.drawRect(left, Math.max(top, yFill), right, yThresh, sFillPaint);
            }
            canvas.drawLine(left, yThresh, right, yThresh, sDividerPaint);
        } else if (rtl) {
            // 0% at right, 100% at left
            float xThresh = left + w * (1.0f - threshold);
            float xFill = left + w * (1.0f - frac);
            float unfilledRight = (frac > threshold) ? Math.max(left, xFill) : xThresh;
            if (unfilledRight > left) {
                canvas.drawRect(left, top, unfilledRight, bottom, sTrackPaint);
            }
            if (frac > threshold && xThresh > xFill) {
                canvas.drawRect(Math.max(left, xFill), top, xThresh, bottom, sFillPaint);
            }
            canvas.drawLine(xThresh, top, xThresh, bottom, sDividerPaint);
        } else {
            // Horizontal LTR: 0% at left, 100% at right
            float xThresh = left + w * threshold;
            float xFill = left + w * frac;
            float unfilledLeft = (frac > threshold) ? Math.min(right, xFill) : xThresh;
            if (right > unfilledLeft) {
                canvas.drawRect(unfilledLeft, top, right, bottom, sTrackPaint);
            }
            if (frac > threshold && xFill > xThresh) {
                canvas.drawRect(xThresh, top, Math.min(right, xFill), bottom, sFillPaint);
            }
            canvas.drawLine(xThresh, top, xThresh, bottom, sDividerPaint);
        }
    }

    private static void ensureCfgObserver(View view) {
        if (view != null) {
            sLastSliderRef = new WeakReference<View>(view);
        }
        if (sCfgObserverRegistered) return;
        ContentResolver cr = view != null && view.getContext() != null
                ? view.getContext().getContentResolver()
                : ConfigStore.getResolver();
        if (cr == null) return;
        try {
            Uri uri = Settings.Global.getUriFor(ConfigStore.GLOBAL_CFG_KEY);
            if (uri != null) {
                cr.registerContentObserver(uri, false, new CfgRefreshObserver(new Handler(Looper.getMainLooper())));
                sCfgObserverRegistered = true;
            }
        } catch (Throwable ignored) {}
    }

    private static final class CfgRefreshObserver extends ContentObserver {
        CfgRefreshObserver(Handler h) {
            super(h);
        }

        @Override
        public void onChange(boolean selfChange) {
            ConfigStore.invalidateCache();
            View v = sLastSliderRef.get();
            if (v != null) {
                try { v.invalidate(); } catch (Throwable ignored) {}
            }
        }
    }

    private static final class QsSeekBarDrawHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            Object self = param.thisObject;
            if (!(self instanceof View) || !isBrightnessQsSeekBar(self)) return;
            View view = (View) self;
            ensureCfgObserver(view);
            float threshold = getActiveThreshold();
            if (threshold <= 0f) return;
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Canvas)) return;
            Canvas canvas = (Canvas) param.args[0];
            int w = view.getWidth();
            int h = view.getHeight();
            if (w <= 0 || h <= 0) return;

            try {
                boolean vertical = sVerticalF != null && sVerticalF.getBoolean(self);
                int cur = sCurProgF != null ? sCurProgF.getInt(self) : 0;
                int max = sMaxProgF != null ? sMaxProgF.getInt(self) : 100;
                int min = sMinProgF != null ? sMinProgF.getInt(self) : 0;
                int range = max - min;
                if (range <= 0) return;
                float frac = (cur * 1.0f) / (float) range;
                boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                float density = view.getResources().getDisplayMetrics().density;
                // VivoQsSeekBar#onDraw already called canvas.clipPath(getCustomPath())
                drawZone(canvas, 0f, 0f, (float) w, (float) h, frac, threshold, vertical, rtl, density);
            } catch (Throwable ignored) {}
        }
    }

    private static final class ClassicToggleSeekBarDrawHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            Object self = param.thisObject;
            if (!(self instanceof SeekBar)) return;
            if (!self.getClass().getName().endsWith(".ToggleSeekBar")) return;
            SeekBar sb = (SeekBar) self;
            ensureCfgObserver(sb);
            float threshold = getActiveThreshold();
            if (threshold <= 0f) return;
            if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Canvas)) return;
            int max = sb.getMax();
            if (max <= 0) return;
            Drawable d = sb.getProgressDrawable();
            if (d == null) return;
            Rect b = d.getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;

            Canvas canvas = (Canvas) param.args[0];
            float frac = (sb.getProgress() * 1.0f) / (float) max;
            boolean rtl = sb.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            float density = sb.getResources().getDisplayMetrics().density;

            int save = canvas.save();
            try {
                canvas.translate(sb.getPaddingLeft(), sb.getPaddingTop());
                sTmpRect.set(b);
                float r = b.height() * 0.5f;
                sTmpClip.reset();
                sTmpClip.addRoundRect(sTmpRect, r, r, Path.Direction.CW);
                canvas.clipPath(sTmpClip);
                drawZone(canvas, b.left, b.top, b.right, b.bottom, frac, threshold, false, rtl, density);
            } finally {
                canvas.restoreToCount(save);
            }
        }
    }
}
