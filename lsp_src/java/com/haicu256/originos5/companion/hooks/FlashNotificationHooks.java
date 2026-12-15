package com.haicu256.originos5.companion.hooks;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Camera Flash Notification (system_server, Android 15 / OriginOS 5):
 * Hooks NotificationAttentionHelper#buzzBeepBlinkLocked (primary on API 35, triggers only when
 * Android genuinely alerted: return value > 0) with fallback to NotificationManagerService.
 * Default when enabled: screen-off only (opt-in flash_notif_screen_on), respects DND, active
 * camera, and user-enabled flashlight via CameraManager.TorchCallback.
 */
public final class FlashNotificationHooks {
    private static final long COOLDOWN_MS = 1500L;
    private static final int BLINK_COUNT = 2;
    private static final long BLINK_MS = 200L;

    private static final Set<String> NOISY_SYSTEM_PKGS = new HashSet<String>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.android.providers.downloads",
            "com.android.bluetooth",
            "com.android.nfc",
            "com.android.vending",
            "com.vivo.abe",
            "com.vivo.daemonService",
            "com.vivo.pem",
            "com.iqoo.powersaving",
            "com.iqoo.secure"
    ));

    private static volatile Field sHelperContextField;
    private static volatile HandlerThread sFlashThread;
    private static volatile Handler sFlashHandler;
    private static volatile String sRearFlashCamId;
    private static volatile boolean sTorchCbRegistered = false;
    private static volatile boolean sTorchOnByUser = false;
    private static volatile boolean sCameraUnavailable = false;
    private static volatile long sLastTriggerMs = 0L;
    private static final AtomicBoolean sFlashingByUs = new AtomicBoolean(false);

    private FlashNotificationHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> nahCls = XposedHelpers.findClassIfExists(
                    "com.android.server.notification.NotificationAttentionHelper", cl);
            if (nahCls != null) {
                sHelperContextField = MultiAudioHooks.findField(nahCls, "mContext");
                BuzzBeepBlinkHook cb = new BuzzBeepBlinkHook(true);
                Method[] methods = nahCls.getDeclaredMethods();
                for (int i = 0; i < methods.length; i++) {
                    Method m = methods[i];
                    if ("buzzBeepBlinkLocked".equals(m.getName()) && m.getParameterTypes().length >= 1) {
                        XposedBridge.hookMethod(m, cb);
                        count++;
                    }
                }
            }
            if (count == 0) {
                Class<?> nmsCls = XposedHelpers.findClassIfExists(
                        "com.android.server.notification.NotificationManagerService", cl);
                if (nmsCls != null) {
                    sHelperContextField = MultiAudioHooks.findField(nmsCls, "mContext");
                    BuzzBeepBlinkHook cb = new BuzzBeepBlinkHook(false);
                    Method[] methods = nmsCls.getDeclaredMethods();
                    for (int i = 0; i < methods.length; i++) {
                        Method m = methods[i];
                        if ("notifyListenersPostedAndLogLocked".equals(m.getName()) && m.getParameterTypes().length >= 1) {
                            XposedBridge.hookMethod(m, cb);
                            count++;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR FlashNotification: " + t);
        }
        return count;
    }

    static void onAlertingRecord(Object hostObj, Object record) {
        if (record == null) return;
        StatusBarNotification sbn = extractSbn(record);
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.isEmpty()) return;

        Set<String> allow = ConfigStore.getPkgList("flash_notif_pkgs", null);
        if (allow.isEmpty()) {
            if (NOISY_SYSTEM_PKGS.contains(pkg) || pkg.startsWith("com.qualcomm.")) return;
        } else {
            if (!allow.contains(pkg)) return;
        }

        Notification notif = sbn.getNotification();
        if (notif == null) return;
        int flags = notif.flags;
        if ((flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
        if ((flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return;
        if ((flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        int importance = extractImportance(record);
        if (importance >= 0 && importance < NotificationManager.IMPORTANCE_DEFAULT) return;
        if (isRecordIntercepted(record)) return;

        Context ctx = resolveContext(hostObj);
        if (ctx == null) return;

        boolean allowScreenOn = ConfigStore.isEnabled("flash_notif_screen_on", false);
        if (!allowScreenOn) {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isInteractive()) return;
        }

        try {
            int zen = Settings.Global.getInt(ctx.getContentResolver(), "zen_mode", 0);
            if (zen != 0) return;
        } catch (Throwable ignored) {}

        long now = SystemClock.elapsedRealtime();
        if (now - sLastTriggerMs < COOLDOWN_MS) return;
        sLastTriggerMs = now;

        Handler h = ensureFlashHandler();
        h.post(new FlashSequenceTask(ctx, allowScreenOn));
    }

    private static synchronized Handler ensureFlashHandler() {
        if (sFlashHandler != null) return sFlashHandler;
        HandlerThread t = new HandlerThread("O5HF-FlashNotif");
        t.start();
        sFlashThread = t;
        sFlashHandler = new Handler(t.getLooper());
        return sFlashHandler;
    }

    static void ensureTorchCallback(CameraManager cm, Handler handler) {
        if (sTorchCbRegistered) return;
        synchronized (FlashNotificationHooks.class) {
            if (sTorchCbRegistered) return;
            try {
                cm.registerTorchCallback(new TorchGuardCallback(), handler);
                sTorchCbRegistered = true;
            } catch (Throwable ignored) {}
        }
    }

    static String resolveRearFlashCamId(CameraManager cm) {
        if (sRearFlashCamId != null) return sRearFlashCamId;
        try {
            String[] ids = cm.getCameraIdList();
            String fallback = null;
            for (int i = 0; i < ids.length; i++) {
                String id = ids[i];
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (!Boolean.TRUE.equals(hasFlash)) continue;
                if (fallback == null) fallback = id;
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing.intValue() == CameraCharacteristics.LENS_FACING_BACK) {
                    sRearFlashCamId = id;
                    return id;
                }
            }
            sRearFlashCamId = fallback;
            return fallback;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Context resolveContext(Object hostObj) {
        if (hostObj != null) {
            try {
                if (sHelperContextField != null) {
                    Object c = sHelperContextField.get(hostObj);
                    if (c instanceof Context) return (Context) c;
                }
            } catch (Throwable ignored) {}
            try {
                Object c = XposedHelpers.callMethod(hostObj, "getContext");
                if (c instanceof Context) return (Context) c;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static StatusBarNotification extractSbn(Object record) {
        if (record instanceof StatusBarNotification) return (StatusBarNotification) record;
        try {
            Object res = XposedHelpers.callMethod(record, "getSbn");
            if (res instanceof StatusBarNotification) return (StatusBarNotification) res;
        } catch (Throwable ignored) {}
        try {
            Object f = XposedHelpers.getObjectField(record, "sbn");
            if (f instanceof StatusBarNotification) return (StatusBarNotification) f;
        } catch (Throwable ignored) {}
        return null;
    }

    private static int extractImportance(Object record) {
        try {
            Object res = XposedHelpers.callMethod(record, "getImportance");
            if (res instanceof Integer) return ((Integer) res).intValue();
        } catch (Throwable ignored) {}
        return NotificationManager.IMPORTANCE_DEFAULT;
    }

    private static boolean isRecordIntercepted(Object record) {
        try {
            Object res = XposedHelpers.callMethod(record, "isIntercepted");
            if (res instanceof Boolean) return ((Boolean) res).booleanValue();
        } catch (Throwable ignored) {}
        return false;
    }

    private static final class BuzzBeepBlinkHook extends XC_MethodHook {
        private final boolean checkAlertMask;

        BuzzBeepBlinkHook(boolean checkAlertMask) {
            this.checkAlertMask = checkAlertMask;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("flash_notif", false)) return;
            if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
            if (checkAlertMask) {
                Object res = param.getResult();
                if (res instanceof Integer && ((Integer) res).intValue() <= 0) {
                    return;
                }
            }
            onAlertingRecord(param.thisObject, param.args[0]);
        }
    }

    private static final class TorchGuardCallback extends CameraManager.TorchCallback {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            if (cameraId != null && cameraId.equals(sRearFlashCamId) && !sFlashingByUs.get()) {
                sTorchOnByUser = enabled;
                sCameraUnavailable = false;
            }
        }

        @Override
        public void onTorchModeUnavailable(String cameraId) {
            if (cameraId != null && cameraId.equals(sRearFlashCamId) && !sFlashingByUs.get()) {
                sCameraUnavailable = true;
            }
        }
    }

    private static final class ClearFlashingFlagTask implements Runnable {
        @Override
        public void run() {
            sFlashingByUs.set(false);
        }
    }

    private static final class FlashSequenceTask implements Runnable {
        private final Context ctx;
        private final boolean allowScreenOn;

        FlashSequenceTask(Context ctx, boolean allowScreenOn) {
            this.ctx = ctx;
            this.allowScreenOn = allowScreenOn;
        }

        @Override
        public void run() {
            if (!sFlashingByUs.compareAndSet(false, true)) return;
            long token = Binder.clearCallingIdentity();
            CameraManager cm = null;
            String camId = null;
            try {
                cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
                if (cm == null) return;
                Handler h = sFlashHandler;
                if (h != null) ensureTorchCallback(cm, h);
                camId = resolveRearFlashCamId(cm);
                if (camId == null) return;
                if (sTorchOnByUser || sCameraUnavailable) return;

                for (int i = 0; i < BLINK_COUNT; i++) {
                    if (!allowScreenOn) {
                        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                        if (pm != null && pm.isInteractive()) break;
                    }
                    cm.setTorchMode(camId, true);
                    Thread.sleep(BLINK_MS);
                    cm.setTorchMode(camId, false);
                    if (i < BLINK_COUNT - 1) {
                        Thread.sleep(BLINK_MS);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (cm != null && camId != null) {
                    try { cm.setTorchMode(camId, false); } catch (Throwable ignored) {}
                }
                Binder.restoreCallingIdentity(token);
                Handler h = sFlashHandler;
                if (h != null) {
                    h.postDelayed(new ClearFlashingFlagTask(), 120L);
                } else {
                    sFlashingByUs.set(false);
                }
            }
        }
    }
}
