package com.haicu256.originos5.companion.hooks;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import com.haicu256.originos5.companion.ConfigStore;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.ref.WeakReference;

/**
 * Outdoor Brightness Boost (Force HBM, package: android / system_server, OriginOS 5):
 *
 * Clean OLED HBM path (14060 -> 15412 / ~575 -> 1,157 nits on V2361A BOE NT37705)
 * controlled by opt_hbm_mode & opt_hbm_level (1..6):
 * - "slider_85_100" (default, Type 2B): normal slider < 85% keeps HBM OFF; 85%..100% maps
 *   smoothly across HBM steps 1..opt_hbm_level via Settings.System.screen_brightness_float.
 * - "slider_max" (Type 2A): < 98% keeps HBM OFF; >= 98% activates HBM at opt_hbm_level.
 * - "always_on": keeps HBM at opt_hbm_level whenever screen is ON.
 *
 * Verified VivoLcmSre contracts on OriginOS 5:
 * - vivo_max_hbm_limit == -1 disables the HBM cap (any value >= 0 clamps HBM down to that level!).
 * - VivoLcmSre#onHbmLevelChanged(int main) takes displayId (0 = main display), NOT hbm level.
 * - Auto-yields on screen-off or battery temperature >= 45.0C to protect the OLED panel.
 */
public final class DisplayBoostHooks {
    private static final String KEY_HBM = "force_hbm_boost";
    private static final String OPT_HBM_MODE = "hbm_mode";
    private static final String OPT_HBM_LEVEL = "hbm_level";
    private static final String MODE_SLIDER_85_100 = "slider_85_100";
    private static final String MODE_SLIDER_MAX = "slider_max";
    private static final String MODE_ALWAYS_ON = "always_on";

    private static final int SAFE_BATT_TEMP_DECI_C = 450; // 45.0 C
    private static final long TEMP_CACHE_MS = 5000L;

    private static volatile boolean sScreenOn = true;
    private static volatile long sLastTempCheckMs = 0L;
    private static volatile int sCachedTempDeciC = 300;
    private static volatile boolean sObserversRegistered = false;
    private static volatile boolean sApplyingInternal = false;
    private static volatile boolean sWeControlledHbm = false;
    private static volatile int sTargetHbmLevel = 0;
    private static volatile int sLastAppliedHbmLevel = 0;
    private static volatile WeakReference<Object> sSreRef = new WeakReference<Object>(null);

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final Runnable sSyncTask = new SyncStateTask();

    private DisplayBoostHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;

        CaptureSreHook sreCap = new CaptureSreHook();
        Class<?> sreCls = XposedHelpers.findClassIfExists(
                "com.android.server.display.brightness.sre.VivoLcmSre", cl);
        if (sreCls != null) {
            try {
                XposedBridge.hookAllConstructors(sreCls, sreCap);
                count++;
            } catch (Throwable ignored) {}
        }
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.display.brightness.sre.VivoLcmSre",
                "init",
                sreCap);
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.display.brightness.sre.VivoLcmSre",
                "onDisplayStateChanged",
                new DisplayStateHook());
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.display.brightness.sre.VivoLcmSre",
                "onBrightnessChanged",
                new BrightnessSliderHook());
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.display.brightness.sre.VivoLcmSre",
                "isMaxHbmLimitActivated",
                new HbmNoMaxLimitFlagHook());
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.display.brightness.sre.VivoLcmSre",
                "getMaxHbmLimit",
                new HbmNoMaxLimitValueHook());
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.display.brightness.sre.VivoSreDisplayPolicy",
                "mapToFinalHbmLevel",
                new HbmPolicyPassThroughHook());
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.display.brightness.sre.VivoLcmSreDisplay",
                "isAlarmTimeLimitActivated",
                new HbmNoAlarmLimitHook());

        return count;
    }

    static boolean isBatteryTempSafe() {
        long now = SystemClock.uptimeMillis();
        if (sLastTempCheckMs > 0L && now - sLastTempCheckMs < TEMP_CACHE_MS) {
            return sCachedTempDeciC < SAFE_BATT_TEMP_DECI_C;
        }
        int temp = readBatteryTempDeciC();
        if (temp > -500) {
            sCachedTempDeciC = temp;
        }
        sLastTempCheckMs = now;
        return sCachedTempDeciC < SAFE_BATT_TEMP_DECI_C;
    }

    private static int readBatteryTempDeciC() {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/sys/class/power_supply/battery/temp"));
            String line = br.readLine();
            if (line != null) {
                return Integer.parseInt(line.trim());
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
        return -999;
    }

    private static int getConfiguredHbmCap() {
        int v = ConfigStore.getInt(OPT_HBM_LEVEL, 6);
        if (v < 1) return 1;
        if (v > 6) return 6;
        return v;
    }

    private static String getConfiguredHbmMode() {
        String m = ConfigStore.getString(OPT_HBM_MODE, MODE_SLIDER_85_100);
        if (MODE_SLIDER_MAX.equals(m) || MODE_ALWAYS_ON.equals(m)) return m;
        return MODE_SLIDER_85_100;
    }

    private static float readSliderFraction() {
        ContentResolver cr = ConfigStore.getResolver();
        if (cr == null) return 0f;
        try {
            String raw = Settings.System.getString(cr, "screen_brightness_float");
            if (raw != null && !raw.isEmpty()) {
                float f = Float.parseFloat(raw.trim());
                if (f >= 0f && f <= 1.0f) return f;
            }
        } catch (Throwable ignored) {}
        try {
            int bi = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 0);
            if (bi > 0) return Math.min(1.0f, bi / 255.0f);
        } catch (Throwable ignored) {}
        return 0f;
    }

    static int computeDesiredHbmLevel() {
        if (!ConfigStore.isEnabled(KEY_HBM, false) || !sScreenOn || !isBatteryTempSafe()) {
            return 0;
        }
        int cap = getConfiguredHbmCap();
        String mode = getConfiguredHbmMode();
        if (MODE_ALWAYS_ON.equals(mode)) {
            return cap;
        }
        float slider = readSliderFraction();
        if (MODE_SLIDER_MAX.equals(mode)) {
            return slider >= 0.98f ? cap : 0;
        }
        // Default: slider_85_100 (Type 2B) — 85%..100% maps smoothly across 1..cap
        if (slider < 0.85f) {
            return 0;
        }
        float frac = (slider - 0.85f) / 0.15f;
        int lvl = 1 + (int) Math.floor(frac * cap);
        if (lvl > cap) lvl = cap;
        if (lvl < 1) lvl = 1;
        return lvl;
    }

    private static void ensureObserversRegistered() {
        if (sObserversRegistered) return;
        ContentResolver cr = ConfigStore.getResolver();
        if (cr == null) return;
        try {
            SyncObserver obs = new SyncObserver(sMainHandler);
            Uri cfgUri = Settings.Global.getUriFor("o5hf_cfg_v3");
            if (cfgUri != null) cr.registerContentObserver(cfgUri, false, obs);
            Uri briFloatUri = Settings.System.getUriFor("screen_brightness_float");
            if (briFloatUri != null) cr.registerContentObserver(briFloatUri, false, obs);
            Uri briIntUri = Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS);
            if (briIntUri != null) cr.registerContentObserver(briIntUri, false, obs);
            sObserversRegistered = true;
        } catch (Throwable ignored) {}
    }

    private static void scheduleSync(long delayMs) {
        sMainHandler.removeCallbacks(sSyncTask);
        sMainHandler.postDelayed(sSyncTask, delayMs);
    }

    private static void applyLiveState() {
        if (sApplyingInternal) return;
        sApplyingInternal = true;
        try {
            boolean hbmEnabled = ConfigStore.isEnabled(KEY_HBM, false);
            if (hbmEnabled || sWeControlledHbm) {
                int desiredHbm = computeDesiredHbmLevel();
                sTargetHbmLevel = desiredHbm;
                if (desiredHbm != sLastAppliedHbmLevel) {
                    sLastAppliedHbmLevel = desiredHbm;
                    ContentResolver cr = ConfigStore.getResolver();
                    if (cr != null) {
                        if (desiredHbm > 0) {
                            try {
                                // -1 = unlimited (stock default); any value >= 0 clamps HBM!
                                Settings.System.putInt(cr, "vivo_max_hbm_limit", -1);
                            } catch (Throwable ignored) {}
                        }
                        try {
                            Settings.System.putInt(cr, "vivo_hbm_level", desiredHbm);
                        } catch (Throwable ignored) {}
                    }
                    Object sre = sSreRef.get();
                    if (sre != null) {
                        if (desiredHbm > 0) {
                            try {
                                XposedHelpers.callMethod(sre, "onHbmLimitChanged");
                            } catch (Throwable ignored) {}
                        }
                        try {
                            // Parameter is displayId (0 = main display), NOT hbm level!
                            XposedHelpers.callMethod(sre, "onHbmLevelChanged", Integer.valueOf(0));
                        } catch (Throwable ignored) {}
                    }
                }
                sWeControlledHbm = hbmEnabled;
            }
        } finally {
            sApplyingInternal = false;
        }
    }

    private static final class SyncStateTask implements Runnable {
        @Override
        public void run() {
            applyLiveState();
        }
    }

    private static final class SyncObserver extends ContentObserver {
        SyncObserver(Handler h) {
            super(h);
        }

        @Override
        public void onChange(boolean selfChange) {
            onChange(selfChange, null);
        }

        @Override
        public void onChange(boolean selfChange, Uri uri) {
            if (uri == null || uri.toString().contains("o5hf_cfg_v3")) {
                ConfigStore.invalidateCache();
            }
            if (!ConfigStore.isEnabled(KEY_HBM, false) && !sWeControlledHbm) {
                return;
            }
            scheduleSync(60L);
        }
    }

    private static final class CaptureSreHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.thisObject != null) {
                sSreRef = new WeakReference<Object>(param.thisObject);
                ensureObserversRegistered();
            }
        }
    }

    private static final class BrightnessSliderHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled(KEY_HBM, false)) return;
            scheduleSync(50L);
        }
    }

    private static final class DisplayStateHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.args == null || param.args.length < 2) return;
            int displayId = (param.args[0] instanceof Integer) ? ((Integer) param.args[0]).intValue() : 0;
            if (displayId != 0) return;
            int state = (param.args[1] instanceof Integer) ? ((Integer) param.args[1]).intValue() : 0;
            boolean on = (state == 2); // Display.STATE_ON == 2
            sScreenOn = on;
            if (!on) {
                sTargetHbmLevel = 0;
                if (sWeControlledHbm) {
                    scheduleSync(0L);
                } else {
                    sLastAppliedHbmLevel = 0;
                }
            } else if (ConfigStore.isEnabled(KEY_HBM, false)) {
                sLastAppliedHbmLevel = -1;
                scheduleSync(300L);
            }
        }
    }

    private static final class HbmNoMaxLimitFlagHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (sTargetHbmLevel > 0 && isBatteryTempSafe() && sScreenOn) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class HbmNoMaxLimitValueHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (sTargetHbmLevel > 0 && isBatteryTempSafe() && sScreenOn) {
                param.setResult(Integer.valueOf(-1));
            }
        }
    }

    private static final class HbmPolicyPassThroughHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            int target = sTargetHbmLevel;
            if (target <= 0 || !isBatteryTempSafe() || !sScreenOn) return;
            if (param.args != null && param.args.length >= 1 && param.args[0] instanceof Integer) {
                int req = ((Integer) param.args[0]).intValue();
                if (req > 0) {
                    param.setResult(Integer.valueOf(Math.max(req, target)));
                }
            }
        }
    }

    private static final class HbmNoAlarmLimitHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (sTargetHbmLevel > 0 && isBatteryTempSafe() && sScreenOn) {
                param.setResult(Boolean.FALSE);
            }
        }
    }
}
