package com.haicu256.originos5.companion.hooks;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.SystemClock;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Background App Retention for OriginOS 5 (package: android / system_server):
 * Prevents OriginOS RMS auto-cleaner, PEM idle force-stop, and aggressive AOSP cached/empty
 * process trimming from killing background user apps while RAM is still plentiful.
 *
 * Safety guards:
 * - Auto-yields whenever MemAvailable < 900 MB so heavy games / 8 GB RAM devices never stall or OOM.
 * - Keeps native lmkd and Android Cached App Freezer (use_freezer=true) completely intact.
 * - Never blocks user manual actions (Recents swipe single-cleaner, Settings Force Stop, APK install/update).
 * - Custom list bg_retention_pkgs: empty = protect all user-installed apps; non-empty = protect selected apps only.
 */
public final class BgRetentionHooks {
    private static final String FEAT_KEY = "bg_app_retention";
    private static final String MODE_OPT_KEY = "bg_retention_mode";
    private static final String MODE_ALL = "all";
    private static final String MODE_RECENTS_ONLY = "recents_only";
    private static final String MODE_RECENTS_PLUS_LIST = "recents_plus_list";
    private static final String LIST_KEY = "bg_retention_pkgs";
    private static final String FREEZER_KEY = "aosp_cached_freezer";
    private static final String FREEZER_EXEMPT_LIST_KEY = "freezer_exempt_pkgs";

    // Lock-free snapshot of packages currently visible in RecentTasks.mTasks (updated under WM lock, read O(1) in AMS)
    private static volatile Set<String> sRecentPkgs = Collections.emptySet();

    // Yield automatically if MemAvailable drops below 900 MB (921,600 KB)
    private static final long SAFE_MEM_AVAIL_KB = 921600L;
    private static final long MEMINFO_CACHE_MS = 2000L;

    // Context tag for AOSP CachedAppOptimizer unlock:
    // 1 = inside freezeAppAsyncInternalLSP (allow AOSP scheduling for user apps)
    // 2 = inside FreezeHandler#freezeProcess (allow full AOSP freezeBinder + cgroup.freeze)
    private static final ThreadLocal<Integer> sFreezerCtx = new ThreadLocal<Integer>();

    private static volatile long sLastMemCheckMs = 0L;
    private static volatile long sCachedMemAvailKb = 0L;

    private BgRetentionHooks() {}

    public static int init(ClassLoader cl) {
        int count = 0;

        // 1. Vivo RMS batch kill gate: VivoAmsImpl#killProcessByRms(int[], int[], String, boolean)
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.VivoAmsImpl",
                "killProcessByRms",
                new VivoRmsKillHook());

        // 2. Vivo PEM / RMS force-stop gate: VivoAmsImpl#forceStopPackageByRms + AMS#forceStopPackage
        ForceStopGateHook fsHook = new ForceStopGateHook();
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.VivoAmsImpl",
                "forceStopPackageByRms",
                fsHook);
        count += hookAmsForceStopWithReason(cl, fsHook);

        // 3. AOSP OomAdjuster / AMS Vivo gate: RmsInjectorImpl#procCanBeKilledForRms(ProcessRecord, int)
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.vivo.services.rms.RmsInjectorImpl",
                "procCanBeKilledForRms",
                new ProcCanBeKilledHook());

        // 4. ActivityManagerConstants cached/empty trim floors & proactive kill flags
        TrimLimitHook trimHook = new TrimLimitHook();
        Class<?> amcCls = XposedHelpers.findClassIfExists("com.android.server.am.ActivityManagerConstants", cl);
        if (amcCls != null) {
            try {
                XposedBridge.hookAllConstructors(amcCls, trimHook);
                count++;
            } catch (Throwable ignored) {}
        }
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.ActivityManagerConstants",
                "updateKillBgRestrictedCachedIdle",
                new ConstantsFlagHook("mKillBgRestrictedAndCachedIdle", false));
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.ActivityManagerConstants",
                "updateProactiveKillsEnabled",
                new ConstantsFlagHook("mProactiveKillsEnabled", false));
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.ActivityManagerConstants",
                "updateMaxCachedProcesses",
                trimHook);

        // 5. RecentTasks#trimInactiveRecentTasks + lock-free live snapshot of Recents tab packages
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.wm.RecentTasks",
                "trimInactiveRecentTasks",
                new TrimRecentTasksHook());
        RecentTasksSnapshotHook snapHook = new RecentTasksSnapshotHook();
        String[] recentMutators = new String[] {
                "add", "remove", "removeAllVisibleTasks",
                "removeTasksByPackageName", "removeTasksForUserLocked", "loadRecentTasksIfNeeded"
        };
        for (int i = 0; i < recentMutators.length; i++) {
            count += SystemSecurityHooks.hookAll(
                    cl,
                    "com.android.server.wm.RecentTasks",
                    recentMutators[i],
                    snapHook);
        }

        // 6. Native AOSP Cached App Freezer unlock (bypass Vivo's system-app-only gate cleanly)
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.CachedAppOptimizer",
                "freezeAppAsyncInternalLSP",
                new AospFreezerContextHook(1));
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.CachedAppOptimizer$FreezeHandler",
                "freezeProcess",
                new AospFreezerContextHook(2));
        count += SystemSecurityHooks.hookAll(
                cl,
                "com.android.server.am.frozen.FrozenInjectorImpl",
                "isSystemLikedAppInFrozen",
                new AospFreezerGateHook());

        return count;
    }

    private static int hookAmsForceStopWithReason(ClassLoader cl, XC_MethodHook cb) {
        int n = 0;
        Class<?> amsCls = XposedHelpers.findClassIfExists("com.android.server.am.ActivityManagerService", cl);
        if (amsCls == null) return 0;
        try {
            Method[] methods = amsCls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!"forceStopPackage".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                // Match overloads that carry a String reason argument (e.g. 4-arg and 7-arg on Android 15)
                if (pt.length >= 4 && pt[0] == String.class && pt[3] == String.class) {
                    XposedBridge.hookMethod(m, cb);
                    n++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP BgRetention AMS#forceStopPackage: " + t);
        }
        return n;
    }

    static boolean isActiveAndSafe() {
        return ConfigStore.isEnabled(FEAT_KEY, false) && hasSafeMemAvailable();
    }

    static boolean hasSafeMemAvailable() {
        long now = SystemClock.uptimeMillis();
        if (now - sLastMemCheckMs < MEMINFO_CACHE_MS && sLastMemCheckMs > 0L) {
            return sCachedMemAvailKb >= SAFE_MEM_AVAIL_KB;
        }
        long availKb = readMemAvailableKb();
        sCachedMemAvailKb = availKb;
        sLastMemCheckMs = now;
        return availKb >= SAFE_MEM_AVAIL_KB;
    }

    private static long readMemAvailableKb() {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/meminfo"));
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemAvailable:")) {
                    int len = line.length();
                    long val = 0L;
                    boolean seenDigit = false;
                    for (int i = 13; i < len; i++) {
                        char c = line.charAt(i);
                        if (c >= '0' && c <= '9') {
                            val = val * 10L + (c - '0');
                            seenDigit = true;
                        } else if (seenDigit) {
                            break;
                        }
                    }
                    return val;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
        return 0L;
    }

    private static boolean isNeverProtectPkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        return "android".equals(pkg)
                || "com.vivo.pem".equals(pkg)
                || "com.vivo.sps".equals(pkg)
                || "com.vivo.abe".equals(pkg)
                || "com.android.systemui".equals(pkg);
    }

    private static boolean isLikelySystemPkgName(String pkg) {
        if ("com.android.chrome".equals(pkg) || "com.android.vending".equals(pkg)) {
            return false;
        }
        return pkg.startsWith("com.android.")
                || pkg.startsWith("com.vivo.")
                || pkg.startsWith("com.bbk.")
                || pkg.startsWith("com.iqoo.")
                || pkg.startsWith("com.qualcomm.")
                || pkg.startsWith("com.qti.")
                || pkg.startsWith("vendor.")
                || pkg.startsWith("android.");
    }

    private static String getRetentionMode() {
        String m = ConfigStore.getString(MODE_OPT_KEY, MODE_ALL);
        if (MODE_RECENTS_ONLY.equals(m) || MODE_RECENTS_PLUS_LIST.equals(m)) {
            return m;
        }
        return MODE_ALL;
    }

    static boolean shouldProtectProcessRecord(Object proc) {
        if (proc == null) return false;
        try {
            Object infoObj = XposedHelpers.getObjectField(proc, "info");
            if (!(infoObj instanceof ApplicationInfo)) return false;
            ApplicationInfo ai = (ApplicationInfo) infoObj;
            String pkg = ai.packageName;
            if (isNeverProtectPkg(pkg)) return false;
            String mode = getRetentionMode();
            if (MODE_RECENTS_ONLY.equals(mode)) {
                return sRecentPkgs.contains(pkg);
            }
            if (MODE_RECENTS_PLUS_LIST.equals(mode)) {
                if (sRecentPkgs.contains(pkg)) return true;
                return ConfigStore.getPkgList(LIST_KEY, null).contains(pkg);
            }
            Set<String> custom = ConfigStore.getPkgList(LIST_KEY, null);
            if (!custom.isEmpty()) {
                return custom.contains(pkg);
            }
            // Empty list = protect all 3rd-party user apps (plus Gboard if preinstalled as updated app)
            boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!isSystem) return true;
            return "com.google.android.inputmethod.latin".equals(pkg);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean shouldProtectPkgName(String pkg) {
        if (isNeverProtectPkg(pkg)) return false;
        String mode = getRetentionMode();
        if (MODE_RECENTS_ONLY.equals(mode)) {
            return sRecentPkgs.contains(pkg);
        }
        if (MODE_RECENTS_PLUS_LIST.equals(mode)) {
            if (sRecentPkgs.contains(pkg)) return true;
            return ConfigStore.getPkgList(LIST_KEY, null).contains(pkg);
        }
        Set<String> custom = ConfigStore.getPkgList(LIST_KEY, null);
        if (!custom.isEmpty()) {
            return custom.contains(pkg);
        }
        // Lock-free heuristic when only package name is available (never call PackageManager inside AMS lock)
        return !isLikelySystemPkgName(pkg);
    }

    static boolean isManualOrSystemReason(String reason) {
        if (reason == null || reason.isEmpty()) return true;
        String r = reason.toLowerCase(Locale.ROOT);
        return r.contains("single-cleaner")
                || r.contains("one-key")
                || r.contains("onekey")
                || r.contains("recents")
                || r.contains("swipe")
                || r.contains("install")
                || r.contains("uninstall")
                || r.contains("from pid")
                || r.contains("settings")
                || r.contains("shell")
                || r.contains("crash")
                || r.contains("anr")
                || r.contains("user");
    }

    static boolean isAutoBgKillReason(String reason) {
        if (isManualOrSystemReason(reason)) return false;
        String r = reason.toLowerCase(Locale.ROOT);
        return r.contains("cleaner")
                || r.contains("low memory")
                || r.contains("pem")
                || r.contains("rms")
                || r.contains("oom")
                || r.contains("idle")
                || r.contains("trim")
                || r.contains("cache")
                || r.contains("bg");
    }

    static boolean isAutoPemForceStopReason(String reason) {
        if (isManualOrSystemReason(reason)) return false;
        String r = reason.toLowerCase(Locale.ROOT);
        return r.contains("com.vivo.pem")
                || r.contains("by pem")
                || "cleaner".equals(r)
                || "rms".equals(r)
                || "pem".equals(r);
    }

    private static boolean isStealthProtectProcessRecord(Object proc) {
        if (proc == null || !ConfigStore.isEnabled("recents_stealth", false)) return false;
        try {
            Object infoObj = XposedHelpers.getObjectField(proc, "info");
            if (!(infoObj instanceof ApplicationInfo)) return false;
            String pkg = ((ApplicationInfo) infoObj).packageName;
            return pkg != null && ConfigStore.getPkgList("recents_stealth_pkgs", null).contains(pkg);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isStealthCleanerReason(String reason) {
        if (reason == null || reason.isEmpty()) return false;
        String r = reason.toLowerCase(Locale.ROOT);
        if (r.contains("settings") || r.contains("install") || r.contains("uninstall")
                || r.contains("shell") || r.contains("crash") || r.contains("anr")) {
            return false;
        }
        return r.contains("single-cleaner")
                || r.contains("one-key")
                || r.contains("onekey")
                || r.contains("recents")
                || r.contains("swipe")
                || r.contains("speedup")
                || r.contains("cleaner")
                || r.contains("rms")
                || r.contains("pem");
    }

    private static final class VivoRmsKillHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            boolean bgRetActive = isActiveAndSafe();
            boolean stealthActive = ConfigStore.isEnabled("recents_stealth", false);
            if (!bgRetActive && !stealthActive) return;
            if (param.args == null || param.args.length < 3) return;
            if (!(param.args[0] instanceof int[]) || !(param.args[1] instanceof int[])) return;
            String reason = param.args[2] instanceof String ? (String) param.args[2] : null;
            boolean protectBg = bgRetActive && isAutoBgKillReason(reason);
            boolean protectStealth = stealthActive && isStealthCleanerReason(reason);
            if (!protectBg && !protectStealth) return;

            int[] pids = (int[]) param.args[0];
            int[] adjs = (int[]) param.args[1];
            if (pids.length == 0 || pids.length != adjs.length) return;

            try {
                Object ams = XposedHelpers.getObjectField(param.thisObject, "mAms");
                if (ams == null) return;
                Object pidMap = XposedHelpers.getObjectField(ams, "mPidsSelfLocked");
                if (pidMap == null) return;

                boolean[] keep = new boolean[pids.length];
                int keepCount = 0;
                synchronized (pidMap) {
                    for (int i = 0; i < pids.length; i++) {
                        Object pr = XposedHelpers.callMethod(pidMap, "get", pids[i]);
                        boolean shield = pr != null
                                && ((protectBg && shouldProtectProcessRecord(pr))
                                || (protectStealth && isStealthProtectProcessRecord(pr)));
                        if (shield) {
                            keep[i] = false;
                        } else {
                            keep[i] = true;
                            keepCount++;
                        }
                    }
                }
                if (keepCount == pids.length) return;
                if (keepCount == 0) {
                    param.setResult(Boolean.FALSE);
                    return;
                }
                int[] filteredPids = new int[keepCount];
                int[] filteredAdjs = new int[keepCount];
                int dst = 0;
                for (int i = 0; i < pids.length; i++) {
                    if (keep[i]) {
                        filteredPids[dst] = pids[i];
                        filteredAdjs[dst] = adjs[i];
                        dst++;
                    }
                }
                param.args[0] = filteredPids;
                param.args[1] = filteredAdjs;
            } catch (Throwable ignored) {}
        }
    }

    private static final class ForceStopGateHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!isActiveAndSafe()) return;
            if (param.args == null || param.args.length < 3) return;
            String pkg = param.args[0] instanceof String ? (String) param.args[0] : null;
            String reason = null;
            if (param.args.length >= 4 && param.args[3] instanceof String) {
                reason = (String) param.args[3];
            } else if (param.args[2] instanceof String) {
                reason = (String) param.args[2];
            }
            if (!isAutoPemForceStopReason(reason)) return;
            if (shouldProtectPkgName(pkg)) {
                param.setResult(null);
            }
        }
    }

    private static final class ProcCanBeKilledHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!isActiveAndSafe()) return;
            if (param.args == null || param.args.length < 2) return;
            int reasonCode = (param.args[1] instanceof Integer) ? ((Integer) param.args[1]).intValue() : -1;
            // Verified OriginOS 5 services.jar reasonCodes:
            // 2 = cached #, 3 = empty # (too many empty), 4 = empty for (idle timeout), 7 = excessive cpu.
            // Intentionally allow reasonCode 1 ("swap low and too many cached") under swap emergency.
            if (reasonCode != 2 && reasonCode != 3 && reasonCode != 4 && reasonCode != 7) {
                return;
            }
            if (shouldProtectProcessRecord(param.args[0])) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class ConstantsFlagHook extends XC_MethodHook {
        private final String fieldName;
        private final boolean value;

        ConstantsFlagHook(String fieldName, boolean value) {
            this.fieldName = fieldName;
            this.value = value;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled(FEAT_KEY, false)) return;
            if (param.thisObject == null) return;
            try {
                XposedHelpers.setBooleanField(param.thisObject, fieldName, value);
            } catch (Throwable ignored) {}
        }
    }

    private static final class TrimLimitHook extends XC_MethodHook {
        private static void raiseFloor(Object target, String fieldName, int minVal) {
            try {
                java.lang.reflect.Field f = target.getClass().getDeclaredField(fieldName);
                f.setAccessible(true);
                if (f.getInt(target) < minVal) {
                    f.setInt(target, minVal);
                }
            } catch (Throwable ignored) {}
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled(FEAT_KEY, false)) return;
            if (param.thisObject == null) return;
            raiseFloor(param.thisObject, "CUR_TRIM_EMPTY_PROCESSES", 32);
            raiseFloor(param.thisObject, "CUR_TRIM_CACHED_PROCESSES", 32);
            try {
                XposedHelpers.setBooleanField(param.thisObject, "mKillBgRestrictedAndCachedIdle", false);
            } catch (Throwable ignored) {}
            try {
                XposedHelpers.setBooleanField(param.thisObject, "mProactiveKillsEnabled", false);
            } catch (Throwable ignored) {}
        }
    }

    private static final class TrimRecentTasksHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!isActiveAndSafe()) return;
            param.setResult(null);
        }
    }

    private static String extractTaskPkg(Object task) {
        if (task == null) return null;
        try {
            Object ra = XposedHelpers.getObjectField(task, "realActivity");
            if (ra instanceof ComponentName) {
                String p = ((ComponentName) ra).getPackageName();
                if (p != null && !p.isEmpty()) return p;
            }
            Object oa = XposedHelpers.getObjectField(task, "origActivity");
            if (oa instanceof ComponentName) {
                String p = ((ComponentName) oa).getPackageName();
                if (p != null && !p.isEmpty()) return p;
            }
            Object inObj = XposedHelpers.getObjectField(task, "intent");
            if (inObj instanceof Intent) {
                Intent in = (Intent) inObj;
                ComponentName cn = in.getComponent();
                if (cn != null && cn.getPackageName() != null && !cn.getPackageName().isEmpty()) {
                    return cn.getPackageName();
                }
                String p = in.getPackage();
                if (p != null && !p.isEmpty()) return p;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static final class RecentTasksSnapshotHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (param.thisObject == null) return;
            try {
                Object listObj = XposedHelpers.getObjectField(param.thisObject, "mTasks");
                if (!(listObj instanceof List)) return;
                List<?> tasks = (List<?>) listObj;
                int sz = tasks.size();
                if (sz == 0) {
                    sRecentPkgs = Collections.emptySet();
                    return;
                }
                HashSet<String> next = new HashSet<String>(sz * 2);
                for (int i = 0; i < sz; i++) {
                    String pkg = extractTaskPkg(tasks.get(i));
                    if (pkg != null && !pkg.isEmpty()) {
                        next.add(pkg);
                    }
                }
                sRecentPkgs = Collections.unmodifiableSet(next);
            } catch (Throwable ignored) {}
        }
    }

    static boolean shouldAospFreeze(Object proc) {
        if (proc == null) return false;
        try {
            Object infoObj = XposedHelpers.getObjectField(proc, "info");
            if (!(infoObj instanceof ApplicationInfo)) return false;
            ApplicationInfo ai = (ApplicationInfo) infoObj;
            String pkg = ai.packageName;
            if (isNeverProtectPkg(pkg)) return false;
            // Only extend AOSP CachedAppOptimizer to 3rd-party user apps; leave system apps to stock ROM logic
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) return false;
            // Auto-exempt user's socket keep-alive list when notif_unfreeze_socket is active
            if (ConfigStore.isEnabled("notif_unfreeze_socket", false)) {
                Set<String> socketPkgs = ConfigStore.getPkgList("notif_socket_pkgs", null);
                if (socketPkgs.contains(pkg)) return false;
            }
            Set<String> exempt = ConfigStore.getPkgList(FREEZER_EXEMPT_LIST_KEY, null);
            if (exempt.contains(pkg)) return false;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class AospFreezerContextHook extends XC_MethodHook {
        private final Integer mode;

        AospFreezerContextHook(int mode) {
            this.mode = Integer.valueOf(mode);
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled(FREEZER_KEY, false)) return;
            if (param.args != null && param.args.length >= 1 && shouldAospFreeze(param.args[0])) {
                sFreezerCtx.set(mode);
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (sFreezerCtx.get() != null) {
                sFreezerCtx.remove();
            }
        }
    }

    private static final class AospFreezerGateHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            Integer ctx = sFreezerCtx.get();
            if (ctx == null) return;
            if (ctx.intValue() == 1) {
                // Inside freezeAppAsyncInternalLSP: allow AOSP to schedule cgroup+binder freeze
                param.setResult(Boolean.TRUE);
            } else if (ctx.intValue() == 2) {
                // Inside FreezeHandler#freezeProcess: run full AOSP freezeBinder before cgroup.freeze
                param.setResult(Boolean.FALSE);
            }
        }
    }
}
