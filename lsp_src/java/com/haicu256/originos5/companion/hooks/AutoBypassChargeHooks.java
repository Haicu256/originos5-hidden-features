package com.haicu256.originos5.companion.hooks;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Hardware Bypass Charging & Auto Direct-Drive (package: android, OriginOS 5):
 * - Runs inside BatteryService#processValuesLocked (0 daemon RAM, 0 polling).
 * - Bridges stock OriginOS "Direct Power / Bypass Charging" toggle
 *   (settings_battery_charge_director / settings_battery_charge_director_game_cube)
 *   to /sys/class/cms_class/disable_charge (via direct write + init.rc sys.vivo.disable_charge)
 *   on devices whose kernel lacks /sys/class/cms_class/game_bypass_charge_flag (e.g. V2361A).
 * - Supports Auto % Direct-Drive / Input-Suspend cutoff via auto_bypass_charge.
 * - Always restores normal charging when disabled, unplugged (in direct_drive), or battery <= 15%
 *   (or < 20% for stock bypass bridge).
 */
public final class AutoBypassChargeHooks {
    private static final String NODE_DISABLE_CHARGE = "/sys/class/cms_class/disable_charge";
    private static final String NODE_KEEP_CHG_SOC = "/sys/class/cms_class/keep_chg_soc";
    private static final String NODE_STOCK_BYPASS = "/sys/class/cms_class/game_bypass_charge_flag";
    private static final String PROP_STOCK_BYPASS = "persist.vivo.game_bypass_charge_flag";
    private static final String PROP_DISABLE_CHARGE = "sys.vivo.disable_charge";
    private static final String SECURE_DIRECTOR = "settings_battery_charge_director";
    private static final String SECURE_DIRECTOR_GC = "settings_battery_charge_director_game_cube";
    private static final String MODE_DIRECT_DRIVE = "direct_drive";
    private static final String MODE_INPUT_SUSPEND = "input_suspend";

    private static volatile Field sHealthInfoField;
    private static volatile Field sLevelField;
    private static volatile Field sAcField;
    private static volatile Field sUsbField;
    private static volatile Field sWirelessField;
    private static volatile Field sDockField;
    private static volatile String sActiveMode = null;
    private static volatile boolean sStockBypassActive = false;
    private static volatile boolean sObserverRegistered = false;
    private static volatile int sLastLevel = -1;
    private static volatile boolean sLastPlugged = false;
    private static volatile Boolean sNeedsStockBridge = null;

    private AutoBypassChargeHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;
        Class<?> bsCls = XposedHelpers.findClassIfExists("com.android.server.BatteryService", cl);
        if (bsCls == null) return 0;
        sHealthInfoField = MultiAudioHooks.findField(bsCls, "mHealthInfo");
        try {
            Method[] methods = bsCls.getDeclaredMethods();
            ProcessValuesHook hook = new ProcessValuesHook();
            for (int i = 0; i < methods.length; i++) {
                if ("processValuesLocked".equals(methods[i].getName())
                        && methods[i].getParameterTypes().length == 1) {
                    XposedBridge.hookMethod(methods[i], hook);
                    count++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR AutoBypass hook: " + t);
        }
        return count;
    }

    private static final Runnable sRecheckTask = new Runnable() {
        @Override
        public void run() {
            int lvl = sLastLevel;
            if (lvl >= 0) {
                evaluate(lvl, sLastPlugged);
            }
        }
    };

    private static final class DirectorObserver extends ContentObserver {
        private final Handler mHandler;

        DirectorObserver(Handler h) {
            super(h);
            mHandler = h;
        }

        @Override
        public void onChange(boolean selfChange) {
            int lvl = sLastLevel;
            if (lvl >= 0) {
                evaluate(lvl, sLastPlugged);
                // Re-check briefly after Settings write so persist.vivo.game_bypass_charge_flag settles
                mHandler.removeCallbacks(sRecheckTask);
                mHandler.postDelayed(sRecheckTask, 250L);
            }
        }
    }

    private static void ensureDirectorObserver() {
        if (sObserverRegistered) return;
        ContentResolver cr = ConfigStore.getResolver();
        if (cr == null) return;
        synchronized (AutoBypassChargeHooks.class) {
            if (sObserverRegistered) return;
            try {
                Handler h = new Handler(Looper.getMainLooper());
                ContentObserver obs = new DirectorObserver(h);
                cr.registerContentObserver(Settings.Secure.getUriFor(SECURE_DIRECTOR), false, obs);
                cr.registerContentObserver(Settings.Secure.getUriFor(SECURE_DIRECTOR_GC), false, obs);
                sObserverRegistered = true;
            } catch (Throwable ignored) {}
        }
    }

    private static boolean needsStockBridge() {
        Boolean cached = sNeedsStockBridge;
        if (cached != null) return cached.booleanValue();
        boolean missingStockNode = !new File(NODE_STOCK_BYPASS).exists() && new File(NODE_DISABLE_CHARGE).exists();
        sNeedsStockBridge = Boolean.valueOf(missingStockNode);
        return missingStockNode;
    }

    private static boolean isStockDirectorEnabled() {
        if (!ConfigStore.isEnabled("bypass_charge", false)) return false;
        if (!needsStockBridge()) return false;
        // Both FuelSummary (Global) and GameCube (Game Space) set persist.vivo.game_bypass_charge_flag=1
        // only while bypass charging is actively engaged, and reset it to 0 on exit/toggle-off.
        return "1".equals(getSysProp(PROP_STOCK_BYPASS, "0"));
    }

    private static void evaluateFromBatteryService(Object bs) {
        if (bs == null || sHealthInfoField == null) return;
        ensureDirectorObserver();
        try {
            Object hi = sHealthInfoField.get(bs);
            if (hi == null) return;
            Class<?> hiCls = hi.getClass();
            if (sLevelField == null) sLevelField = MultiAudioHooks.findField(hiCls, "batteryLevel");
            if (sAcField == null) sAcField = MultiAudioHooks.findField(hiCls, "chargerAcOnline");
            if (sUsbField == null) sUsbField = MultiAudioHooks.findField(hiCls, "chargerUsbOnline");
            if (sWirelessField == null) sWirelessField = MultiAudioHooks.findField(hiCls, "chargerWirelessOnline");
            if (sDockField == null) sDockField = MultiAudioHooks.findField(hiCls, "chargerDockOnline");
            if (sLevelField == null) return;

            int level = sLevelField.getInt(hi);
            boolean plugged = (sAcField != null && sAcField.getBoolean(hi))
                    || (sUsbField != null && sUsbField.getBoolean(hi))
                    || (sWirelessField != null && sWirelessField.getBoolean(hi))
                    || (sDockField != null && sDockField.getBoolean(hi));
            sLastLevel = level;
            sLastPlugged = plugged;
            evaluate(level, plugged);
        } catch (Throwable ignored) {}
    }

    private static synchronized void evaluate(int level, boolean plugged) {
        // 1. Stock OriginOS Bypass Charging bridge (matches FuelSummary threshold: plugged && level >= 20%)
        boolean wantStockBypass = isStockDirectorEnabled() && plugged && level >= 20;
        if (wantStockBypass) {
            if (!sStockBypassActive || readNodeInt(NODE_DISABLE_CHARGE) != 1) {
                if (setDisableCharge(true)) {
                    sStockBypassActive = true;
                    sActiveMode = null;
                }
            }
            return;
        } else if (sStockBypassActive) {
            sStockBypassActive = false;
            // Only clear disable_charge (preserve keep_chg_soc for native charge_limit)
            if (!ConfigStore.isEnabled("auto_bypass_charge", false)) {
                setDisableCharge(false);
                sActiveMode = null;
                return;
            }
        }

        // 2. Auto % Direct-Drive / Input-Suspend cutoff
        // IMPORTANT: only clear cutoff when sActiveMode != null (owned by auto_bypass_charge)
        // so we never clobber stock charge_limit (keep_chg_soc) or manual disable_charge.
        boolean enabled = ConfigStore.isEnabled("auto_bypass_charge", false);
        if (!enabled || level <= 15) {
            if (sActiveMode != null) {
                clearCutoff();
                sActiveMode = null;
            }
            return;
        }

        int target = ConfigStore.getInt("bypass_target_pct", 85);
        if (target < 20) target = 20;
        if (target > 100) target = 100;
        int delta = ConfigStore.getInt("bypass_resume_delta", 3);
        if (delta < 1) delta = 1;
        if (delta > 10) delta = 10;
        int resumeAt = target - delta;
        if (resumeAt < 15) resumeAt = 15;

        String desired = ConfigStore.getString("bypass_cutoff_mode", MODE_DIRECT_DRIVE);
        if (!MODE_INPUT_SUSPEND.equals(desired)) {
            desired = MODE_DIRECT_DRIVE;
        }

        boolean isSuspendActive = MODE_INPUT_SUSPEND.equals(sActiveMode);
        if (!plugged && !isSuspendActive) {
            if (sActiveMode != null) {
                clearCutoff();
                sActiveMode = null;
            }
            return;
        }

        if (level >= target) {
            boolean needApply = !desired.equals(sActiveMode)
                    || (MODE_DIRECT_DRIVE.equals(desired) && readNodeInt(NODE_DISABLE_CHARGE) != 1)
                    || (MODE_INPUT_SUSPEND.equals(desired) && !isKeepSocCutoffActive());
            if (needApply) {
                applyCutoff(desired);
            }
        } else if (level <= resumeAt) {
            if (sActiveMode != null) {
                clearCutoff();
                sActiveMode = null;
            }
        } else if (sActiveMode != null && !desired.equals(sActiveMode)) {
            applyCutoff(desired);
        }
    }

    private static void applyCutoff(String mode) {
        if (MODE_INPUT_SUSPEND.equals(mode)) {
            setDisableCharge(false);
            if (writeNode(NODE_KEEP_CHG_SOC, "15")) {
                sActiveMode = MODE_INPUT_SUSPEND;
            }
        } else {
            writeNode(NODE_KEEP_CHG_SOC, "100");
            if (setDisableCharge(true)) {
                sActiveMode = MODE_DIRECT_DRIVE;
            }
        }
    }

    private static void clearCutoff() {
        setDisableCharge(false);
        writeNode(NODE_KEEP_CHG_SOC, "100");
    }

    private static boolean setDisableCharge(boolean disable) {
        String val = disable ? "1" : "0";
        boolean ok = writeNode(NODE_DISABLE_CHARGE, val);
        // Also trigger init.rc: "on property:sys.vivo.disable_charge=*" -> writes cms_class/disable_charge as root
        if (setSysProp(PROP_DISABLE_CHARGE, val)) {
            ok = true;
        }
        return ok;
    }

    private static String getSysProp(String key, String defaultVal) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getDeclaredMethod("get", String.class, String.class);
            Object res = get.invoke(null, key, defaultVal);
            return res instanceof String ? (String) res : defaultVal;
        } catch (Throwable t) {
            return defaultVal;
        }
    }

    private static boolean setSysProp(String key, String value) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method set = sp.getDeclaredMethod("set", String.class, String.class);
            set.invoke(null, key, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isKeepSocCutoffActive() {
        int v = readNodeInt(NODE_KEEP_CHG_SOC);
        return v >= 1 && v <= 99;
    }

    private static int readNodeInt(String path) {
        File f = new File(path);
        if (!f.exists() || !f.canRead()) return -1;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(f));
            String line = br.readLine();
            if (line == null) return -1;
            return Integer.parseInt(line.trim());
        } catch (Throwable ignored) {
            return -1;
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean writeNode(String path, String value) {
        File f = new File(path);
        if (!f.exists() || !f.canWrite()) return false;
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(value.getBytes());
            out.flush();
            return true;
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "AutoBypass write failed " + path + ": " + t.getMessage());
            return false;
        } finally {
            if (out != null) {
                try { out.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static final class ProcessValuesHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            evaluateFromBatteryService(param.thisObject);
        }
    }
}
