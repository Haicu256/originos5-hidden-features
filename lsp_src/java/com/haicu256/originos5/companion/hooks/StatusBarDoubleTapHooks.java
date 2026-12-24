package com.haicu256.originos5.companion.hooks;

import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Consumer;

/**
 * Status Bar Double-Tap Gestures (package: com.android.systemui, OriginOS 5):
 * - Hooks PhoneStatusBarView#onInterceptTouchEvent/onTouchEvent AND
 *   VivoStatusBarIsLandInjector#onIslandTouch so double-tap works even while Origin Island is active.
 * - Independent Left (0-50%) and Right (50-100%) actions:
 *   sleep | screenshot | screen_record | flashlight | launch_app | none
 */
public final class StatusBarDoubleTapHooks {
    private static final long MAX_SINGLE_TAP_MS = 260L;
    private static final long MIN_DOUBLE_TAP_GAP_MS = 35L;
    private static final long MAX_DOUBLE_TAP_MS = 340L;

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static volatile ClassLoader sSysUiCl;

    // UI-thread tap tracker
    private static long sLastEventTime = -1L;
    private static int sLastAction = -1;
    private static float sDownX = 0f;
    private static float sDownY = 0f;
    private static long sDownTime = 0L;
    private static boolean sMoved = false;
    private static float sLastTapX = 0f;
    private static float sLastTapY = 0f;
    private static long sLastTapTime = 0L;
    private static boolean sLastTapLeft = false;

    // Torch state
    private static volatile String sTorchCamId;
    private static volatile boolean sTorchOn = false;
    private static volatile boolean sTorchCbRegistered = false;
    private static final CameraManager.TorchCallback sTorchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (sTorchCamId == null || sTorchCamId.equals(cameraId)) {
                sTorchOn = enabled;
            }
        }
    };

    private StatusBarDoubleTapHooks() {}

    public static int init(ClassLoader cl) {
        sSysUiCl = cl;
        int count = 0;

        Class<?> psbCls = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView", cl);
        if (psbCls != null) {
            String[] mNames = { "onInterceptTouchEvent", "onTouchEvent" };
            XC_MethodHook cb = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!ConfigStore.isEnabled("status_bar_double_tap", false)) return;
                    if (param.thisObject instanceof View && param.args != null && param.args.length >= 1
                            && param.args[0] instanceof MotionEvent) {
                        View v = (View) param.thisObject;
                        handleTouch(v.getContext(), v, (MotionEvent) param.args[0]);
                    }
                }
            };
            for (int i = 0; i < mNames.length; i++) {
                try {
                    Method m = psbCls.getDeclaredMethod(mNames[i], MotionEvent.class);
                    XposedBridge.hookMethod(m, cb);
                    count++;
                } catch (Throwable ignored) {}
            }
        }

        // Origin Island compatibility bridge
        Class<?> islCls = XposedHelpers.findClassIfExists(
                "com.vivo.systemui.plugin.VivoStatusBarIsLandInjector", cl);
        if (islCls != null) {
            final Field ctxF = MultiAudioHooks.findField(islCls, "mContext");
            final Field stateF = MultiAudioHooks.findField(islCls, "mIslandCurState");
            final Field widthF = MultiAudioHooks.findField(islCls, "mIslandWidth");
            final Field transXF = MultiAudioHooks.findField(islCls, "mIslandTranslationX");
            Method[] methods = islCls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!"onIslandTouch".equals(m.getName())) continue;
                boolean hasEv = false;
                Class<?>[] pt = m.getParameterTypes();
                for (int j = 0; j < pt.length; j++) {
                    if (pt[j] == MotionEvent.class) hasEv = true;
                }
                if (!hasEv) continue;
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!ConfigStore.isEnabled("status_bar_double_tap", false)) return;
                            if (param.args == null) return;
                            View v = null;
                            MotionEvent ev = null;
                            for (int k = 0; k < param.args.length; k++) {
                                if (param.args[k] instanceof View) v = (View) param.args[k];
                                else if (param.args[k] instanceof MotionEvent) ev = (MotionEvent) param.args[k];
                            }
                            if (ev == null) return;
                            Context ctx = v != null ? v.getContext() : null;
                            if (ctx == null && ctxF != null && param.thisObject != null) {
                                try {
                                    Object c = ctxF.get(param.thisObject);
                                    if (c instanceof Context) ctx = (Context) c;
                                } catch (Throwable ignored) {}
                            }
                            if (ctx == null) return;
                            int state = 0;
                            try {
                                if (stateF != null && param.thisObject != null) state = stateF.getInt(param.thisObject);
                            } catch (Throwable ignored) {}
                            if (state == 4) return; // expanded Island card

                            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                            int sbRes = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
                            float sbH = sbRes > 0 ? ctx.getResources().getDimensionPixelSize(sbRes) : (48f * dm.density);
                            float islW = 0f;
                            float transX = 0f;
                            try {
                                if (widthF != null && param.thisObject != null) islW = widthF.getFloat(param.thisObject);
                                if (transXF != null && param.thisObject != null) transX = transXF.getFloat(param.thisObject);
                            } catch (Throwable ignored) {}
                            float cx = dm.widthPixels * 0.5f + transX;
                            float hw = islW * 0.5f;
                            boolean onCapsule = islW > 0f && ev.getRawX() >= (cx - hw) && ev.getRawX() <= (cx + hw);
                            boolean inBand = ev.getRawY() <= (sbH * 1.5f);
                            if (inBand && !onCapsule) {
                                handleTouch(ctx, v, ev);
                            } else if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                                sMoved = true;
                                sLastTapTime = 0L;
                            }
                        }
                    });
                    count++;
                    break;
                } catch (Throwable ignored) {}
            }
        }

        return count;
    }

    private static void handleTouch(Context ctx, View view, MotionEvent ev) {
        if (ctx == null || ev == null) return;
        int action = ev.getActionMasked();
        long eventTime = ev.getEventTime();
        if (eventTime == sLastEventTime && action == sLastAction) return;
        sLastEventTime = eventTime;
        sLastAction = action;

        if (ev.getPointerCount() > 1) {
            sMoved = true;
            return;
        }

        ViewConfiguration vc = ViewConfiguration.get(ctx);
        float touchSlop = vc.getScaledTouchSlop();
        float dtSlop = Math.max(vc.getScaledDoubleTapSlop(), touchSlop * 3f);

        if (action == MotionEvent.ACTION_DOWN) {
            sDownX = ev.getRawX();
            sDownY = ev.getRawY();
            sDownTime = eventTime;
            sMoved = false;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (!sMoved) {
                float dist = (float) Math.hypot(ev.getRawX() - sDownX, ev.getRawY() - sDownY);
                if (dist > touchSlop) sMoved = true;
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            sMoved = true;
        } else if (action == MotionEvent.ACTION_UP) {
            if (sMoved) return;
            if ((eventTime - sDownTime) > MAX_SINGLE_TAP_MS) return;

            int widthPx = Math.max(1, ctx.getResources().getDisplayMetrics().widthPixels);
            boolean isLeft = ev.getRawX() < (widthPx * 0.5f);
            final String chosen = isLeft
                    ? ConfigStore.getString("sb_dt_left_action", "sleep")
                    : ConfigStore.getString("sb_dt_right_action", "screenshot");
            if ("none".equals(chosen)) {
                sLastTapTime = 0L;
                return;
            }

            long dt = eventTime - sLastTapTime;
            float tapDist = (float) Math.hypot(ev.getRawX() - sLastTapX, ev.getRawY() - sLastTapY);
            if (sLastTapTime > 0L && dt >= MIN_DOUBLE_TAP_GAP_MS && dt <= MAX_DOUBLE_TAP_MS
                    && isLeft == sLastTapLeft && tapDist <= dtSlop) {
                sLastTapTime = 0L;
                try {
                    if (view != null) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK,
                                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    } else {
                        Vibrator vib = ctx.getSystemService(Vibrator.class);
                        if (vib != null) {
                            vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
                        }
                    }
                } catch (Throwable ignored) {}
                final String targetPkg = isLeft
                        ? ConfigStore.getString("sb_dt_left_pkg", "")
                        : ConfigStore.getString("sb_dt_right_pkg", "");
                final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
                sMainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        executeAction(appCtx, chosen, targetPkg);
                    }
                });
            } else {
                sLastTapX = ev.getRawX();
                sLastTapY = ev.getRawY();
                sLastTapTime = eventTime;
                sLastTapLeft = isLeft;
            }
        }
    }

    private static void executeAction(Context ctx, String action, String targetPkg) {
        boolean locked = false;
        try {
            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            locked = km != null && km.isKeyguardLocked();
        } catch (Throwable ignored) {}

        if ("sleep".equals(action)) {
            performSleep(ctx);
        } else if ("screenshot".equals(action)) {
            if (!locked) performScreenshot(ctx);
        } else if ("screen_record".equals(action)) {
            if (!locked) performScreenRecord(ctx);
        } else if ("flashlight".equals(action)) {
            toggleFlashlight(ctx);
        } else if ("launch_app".equals(action)) {
            if (!locked) launchApp(ctx, targetPkg);
        }
    }

    private static void performSleep(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            Method m = PowerManager.class.getMethod("goToSleep", long.class);
            m.invoke(pm, Long.valueOf(SystemClock.uptimeMillis()));
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SbDoubleTap sleep err: " + t.getMessage());
        }
    }

    private static void performScreenshot(Context ctx) {
        try {
            Class<?> helperCls = Class.forName("com.android.internal.util.ScreenshotHelper");
            Object helper = helperCls.getConstructor(Context.class).newInstance(ctx);
            Method m = helperCls.getMethod("takeScreenshot", int.class, Handler.class, Consumer.class);
            m.invoke(helper, Integer.valueOf(98), sMainHandler, null);
            return;
        } catch (Throwable ignored) {}
        try {
            ctx.sendBroadcast(new Intent("vivo.intent.action.TAKE_SCREEN_SHOT"));
        } catch (Throwable ignored) {}
    }

    private static void performScreenRecord(Context ctx) {
        try {
            Intent intent = new Intent("vivo.action.ACTION_FLOAT_MAIN_WINDOW");
            intent.setPackage("com.vivo.smartshot");
            intent.putExtra("send_package_name_intent", "com.vivo.upslide");
            intent.putExtra("action_intent", "launch_screen_record");
            if (ctx.startService(intent) != null) return;
        } catch (Throwable ignored) {}
        try {
            Intent fb = new Intent("com.vivo.smartshot.fullscreenrecorder.START");
            fb.setPackage("com.vivo.smartshot");
            ctx.startService(fb);
        } catch (Throwable ignored) {}
    }

    private static void toggleFlashlight(Context ctx) {
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return;
            if (!sTorchCbRegistered) {
                cm.registerTorchCallback(sTorchCallback, sMainHandler);
                sTorchCbRegistered = true;
            }
            String camId = sTorchCamId;
            if (camId == null) {
                String[] ids = cm.getCameraIdList();
                for (int i = 0; i < ids.length; i++) {
                    CameraCharacteristics cc = cm.getCameraCharacteristics(ids[i]);
                    Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                    if (Boolean.TRUE.equals(hasFlash) && facing != null
                            && facing.intValue() == CameraCharacteristics.LENS_FACING_BACK) {
                        camId = ids[i];
                        break;
                    }
                }
                if (camId == null) {
                    for (int i = 0; i < ids.length; i++) {
                        if (Boolean.TRUE.equals(cm.getCameraCharacteristics(ids[i])
                                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                            camId = ids[i];
                            break;
                        }
                    }
                }
                sTorchCamId = camId;
            }
            if (camId == null) return;
            boolean next = !sTorchOn;
            cm.setTorchMode(camId, next);
            sTorchOn = next;
        } catch (Throwable ignored) {}
    }

    private static void launchApp(Context ctx, String rawTarget) {
        if (rawTarget == null) return;
        String trimmed = rawTarget.trim();
        if (trimmed.isEmpty()) return;
        int slash = trimmed.indexOf('/');
        String pkg = slash > 0 ? trimmed.substring(0, slash).trim() : trimmed;
        String rawCls = slash > 0 ? trimmed.substring(slash + 1).trim() : "";
        if (pkg.isEmpty()) return;

        Intent intent = null;
        if (!rawCls.isEmpty()) {
            String fullCls = rawCls.startsWith(".") ? (pkg + rawCls) : rawCls;
            intent = new Intent();
            intent.setComponent(new ComponentName(pkg, fullCls));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        } else {
            PackageManager pm = ctx.getPackageManager();
            intent = pm.getLaunchIntentForPackage(pkg);
            if (intent == null) {
                try {
                    Intent q = new Intent(Intent.ACTION_MAIN).setPackage(pkg);
                    List<ResolveInfo> ris = pm.queryIntentActivities(q, 0);
                    if (ris != null) {
                        for (int i = 0; i < ris.size(); i++) {
                            if (ris.get(i).activityInfo != null && ris.get(i).activityInfo.exported) {
                                intent = new Intent(Intent.ACTION_MAIN);
                                intent.setComponent(new ComponentName(
                                        ris.get(i).activityInfo.packageName, ris.get(i).activityInfo.name));
                                break;
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            }
        }
        if (intent == null) return;

        // Tier 1: SystemUI ActivityStarter
        try {
            ClassLoader cl = sSysUiCl != null ? sSysUiCl : ctx.getClassLoader();
            Class<?> depCls = Class.forName("com.android.systemui.Dependency", false, cl);
            Class<?> starterCls = Class.forName("com.android.systemui.plugins.ActivityStarter", false, cl);
            Object starter = depCls.getMethod("get", Class.class).invoke(null, starterCls);
            if (starter != null) {
                try {
                    Method postM = starterCls.getMethod("postStartActivityDismissingKeyguard",
                            Intent.class, int.class);
                    postM.invoke(starter, intent, Integer.valueOf(0));
                    return;
                } catch (Throwable ignored) {}
                Method startM = starterCls.getMethod("startActivity", Intent.class, boolean.class);
                startM.invoke(starter, intent, Boolean.TRUE);
                return;
            }
        } catch (Throwable ignored) {}

        Bundle opts = null;
        try {
            ActivityOptions ao = ActivityOptions.makeBasic();
            try {
                ActivityOptions.class.getMethod("setPendingIntentBackgroundActivityStartMode", int.class)
                        .invoke(ao, Integer.valueOf(1));
            } catch (Throwable ignored) {}
            opts = ao.toBundle();
        } catch (Throwable ignored) {}

        try {
            UserHandle curUser = (UserHandle) UserHandle.class.getField("CURRENT").get(null);
            Method m = Context.class.getMethod("startActivityAsUser", Intent.class, Bundle.class, UserHandle.class);
            m.invoke(ctx, intent, opts, curUser);
            return;
        } catch (Throwable ignored) {}
        try {
            if (opts != null) ctx.startActivity(intent, opts);
            else ctx.startActivity(intent);
        } catch (Throwable ignored) {}
    }
}
