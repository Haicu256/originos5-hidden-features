package com.haicu256.originos5.companion.hooks;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.ArrayMap;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OriginOS 5 FCM Fix (full system_server stack + opt-in GMS heartbeat) + Selective Recents Keep-Alive:
 * System-server layers (0% GMS injection, preserves Play Integrity 3-green):
 *  1. VivoBroadcastQueueModernImpl: inject FCM into UNFILTER_ACTION_MAP + bypass filterBroadcastIfNeed
 *  2. ActivityManagerService.broadcastIntentLocked: attach FLAG_INCLUDE_STOPPED_PACKAGES for FCM pushes
 *  3. VivoBringupController.shouldPreventStartProcess: allow GMS/system to wake target apps
 *  4. FreezeStateHelperImpl.isKeepFrozenBroadcast: force unfreeze on incoming FCM push
 *  5. PackageManagerService / PackageManagerInternalBase.setPackageStoppedState (fcm_force_stop_wake):
 *     preserve FLAG_STOPPED=false when force-stopping messaging apps so FCM & VoIP calls still wake them
 *  6. NotificationManagerService.cancelAllNotificationsInt (fcm_keep_notif, opt-in):
 *     keep unread notifications when swiped away in Recents (reasons 5, 10020, 10021)
 *  7. Low-Battery Standby (fcm_low_battery_standby, opt-in):
 *     20s after FCM wake, move non-foreground app to STANDBY_BUCKET_RARE (40) & trim idle bg procs
 * Optional GMS layer (fcm_gms_heartbeat, default OFF, requires manually ticking GMS in LSPosed):
 *  8. AlarmManager clamp for MCS/GCM heartbeat alarms (>4.5 min)
 */
public final class FcmAndKeepAliveHooks {
    private static final String ACTION_C2DM_RECEIVE = "com.google.android.c2dm.intent.RECEIVE";
    private static final String ACTION_FCM_EVENT = "com.google.firebase.MESSAGING_EVENT";
    private static final String ACTION_C2DM_REG = "com.google.android.c2dm.intent.REGISTRATION";
    private static final String PKG_GMS = "com.google.android.gms";
    private static final long MAX_HEARTBEAT_DELAY_MS = 270000L; // 4.5 minutes
    private static final long STANDBY_DELAY_MS = 20000L; // 20 seconds

    private static final Set<String> SAFE_CHAT_DEFAULTS = new HashSet<String>(Arrays.asList(
        "com.zing.zalo",
        "com.facebook.orca",
        "com.facebook.katana",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "com.whatsapp",
        "com.discord",
        "com.viber.voip",
        "com.google.android.gm"
    ));

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<String, Runnable> sStandbyTasks = new ConcurrentHashMap<String, Runnable>();

    private FcmAndKeepAliveHooks() {}

    public static int initSystem(ClassLoader cl) {
        int count = 0;

        // 1. Inject FCM actions into VivoBroadcastQueueModernImpl.UNFILTER_ACTION_MAP
        try {
            Class<?> vbq = XposedHelpers.findClassIfExists("com.android.server.am.VivoBroadcastQueueModernImpl", cl);
            if (vbq != null && ConfigStore.isEnabled("fcm_fix", false)) {
                Object mapObj = XposedHelpers.getStaticObjectField(vbq, "UNFILTER_ACTION_MAP");
                if (mapObj instanceof ArrayMap) {
                    @SuppressWarnings("unchecked")
                    ArrayMap<String, ArrayList<String>> map = (ArrayMap<String, ArrayList<String>>) mapObj;
                    synchronized (map) {
                        if (!map.containsKey(ACTION_C2DM_RECEIVE)) {
                            map.put(ACTION_C2DM_RECEIVE, new ArrayList<String>(Arrays.asList(PKG_GMS)));
                        }
                        if (!map.containsKey(ACTION_FCM_EVENT)) {
                            map.put(ACTION_FCM_EVENT, new ArrayList<String>(Arrays.asList("unknown")));
                        }
                    }
                    count++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP UNFILTER_ACTION_MAP inject: " + t);
        }

        // 2. BroadcastController / AMS broadcastIntentLocked -> FLAG_INCLUDE_STOPPED_PACKAGES + standby timer
        count += hookBroadcastIntentLocked(cl);

        // 3. Broadcast filter & frozen broadcast bypass for FCM
        count += SystemSecurityHooks.hookAll(cl, "com.android.server.am.VivoBroadcastQueueModernImpl", "filterBroadcastIfNeed", new FcmBroadcastFilterHook());
        count += SystemSecurityHooks.hookAll(cl, "com.android.server.am.VivoBroadcastQueueModernImpl", "isKeepFrozenBroadcast", new FcmKeepFrozenHook());
        count += SystemSecurityHooks.hookAll(cl, "com.android.server.am.FreezeStateHelperImpl", "isKeepFrozenBroadcast", new FcmKeepFrozenHook());

        // 4. VivoBringupController: allow GMS to wake apps for push notifications
        count += SystemSecurityHooks.hookAll(cl, "com.android.server.am.firewall.VivoBringupController", "shouldPreventStartProcess", new FcmBringupHook());

        // 5. Preserve FLAG_STOPPED=false on Force Stop for messaging / allowlisted apps
        count += hookSetPackageStoppedState(cl, "com.android.server.pm.PackageManagerService");
        count += hookSetPackageStoppedState(cl, "com.android.server.pm.PackageManagerInternalBase");

        // 6. Keep notifications when swiped away in Recents (reasons 5, 10020, 10021)
        count += hookCancelAllNotifications(cl);

        // 7. FreezeStateHelperImpl: protect recents_stealth_pkgs from aggressive freezing
        count += SystemSecurityHooks.hookAll(cl, "com.android.server.am.FreezeStateHelperImpl", "requestFrozen", new StealthFreezeGuardHook());

        // 8. Selective Recents Stealth Keep Alive: swipe removes card WITHOUT killing process
        count += SystemSecurityHooks.hookAll(cl, "com.android.server.am.ActivityManagerService", "removeTaskIfKillNeeded", new RecentsStealthRemoveTaskHook());

        // 9. Zero-GMS-hook Heartbeat Clamp inside system_server AlarmManagerService#setImpl
        //    (clamps GMS GCM_HB_ALARM / GCM_CONN_ALARM without ever injecting into com.google.android.gms!)
        count += SystemSecurityHooks.hookAll(cl, "com.android.server.alarm.AlarmManagerService", "setImpl", new SystemServerGmsHeartbeatHook());

        return count;
    }

    private static int hookBroadcastIntentLocked(ClassLoader cl) {
        String[] candidates = new String[] {
            "com.android.server.am.BroadcastController",
            "com.android.server.am.ActivityManagerService"
        };
        for (int c = 0; c < candidates.length; c++) {
            try {
                Class<?> cls = XposedHelpers.findClassIfExists(candidates[c], cl);
                if (cls == null) continue;
                Method best = null;
                int maxParams = -1;
                Method[] methods = cls.getDeclaredMethods();
                for (int i = 0; i < methods.length; i++) {
                    Method m = methods[i];
                    if (!"broadcastIntentLocked".equals(m.getName())) continue;
                    int n = m.getParameterTypes().length;
                    if (n > maxParams) {
                        maxParams = n;
                        best = m;
                    }
                }
                if (best != null) {
                    Class<?>[] params = best.getParameterTypes();
                    int intentIdx = -1;
                    for (int i = 0; i < params.length; i++) {
                        if (params[i] == Intent.class) {
                            intentIdx = i;
                            break;
                        }
                    }
                    if (intentIdx >= 0) {
                        XposedBridge.hookMethod(best, new FcmBroadcastIntentHook(intentIdx));
                        return 1;
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(HookEntry.TAG + "SKIP broadcastIntentLocked on " + candidates[c] + ": " + t);
            }
        }
        return 0;
    }

    private static int hookSetPackageStoppedState(ClassLoader cl, String className) {
        int hooked = 0;
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(className, cl);
            if (cls == null) return 0;
            Method[] methods = cls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!"setPackageStoppedState".equals(m.getName())) continue;
                Class<?>[] params = m.getParameterTypes();
                int pkgIdx = -1;
                for (int j = 0; j < params.length - 1; j++) {
                    if (params[j] == String.class && params[j + 1] == boolean.class) {
                        pkgIdx = j;
                        break;
                    }
                }
                if (pkgIdx >= 0) {
                    XposedBridge.hookMethod(m, new ForceStopWakeHook(pkgIdx, pkgIdx + 1));
                    hooked++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP setPackageStoppedState on " + className + ": " + t);
        }
        return hooked;
    }

    private static int hookCancelAllNotifications(ClassLoader cl) {
        try {
            Class<?> nms = XposedHelpers.findClassIfExists("com.android.server.notification.NotificationManagerService", cl);
            if (nms == null) return 0;
            Method best = null;
            Method[] methods = nms.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!"cancelAllNotificationsInt".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length >= 8 && p[2] == String.class && p[7] == int.class) {
                    if (best == null || p.length > best.getParameterTypes().length) {
                        best = m;
                    }
                }
            }
            if (best != null) {
                XposedBridge.hookMethod(best, new KeepNotifSwipeHook());
                return 1;
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "SKIP cancelAllNotificationsInt: " + t);
        }
        return 0;
    }

    public static int initUpSlide(ClassLoader cl) {
        // Protect recents_stealth_pkgs from broom "Clear All" in UpSlide
        return SystemSecurityHooks.hookAll(cl, "com.vivo.upslide.speedup.service.KillBgAppsService", "triggerSpeedUp", new UpSlideReserveHook());
    }

    /**
     * Method 2 (opt-in default OFF, red-warned): Direct GMS process hook.
     * Only activates if user explicitly enables fcm_gms_direct_hook AND manually ticks com.google.android.gms in LSPosed.
     */
    public static int initGmsDirect(ClassLoader cl) {
        if (!ConfigStore.isEnabled("fcm_gms_direct_hook", false)) {
            return 0;
        }
        int count = 0;
        count += SystemSecurityHooks.hookAll(cl, "android.app.AlarmManager", "setAndAllowWhileIdle", new GmsDirectHeartbeatHook());
        count += SystemSecurityHooks.hookAll(cl, "android.app.AlarmManager", "setExactAndAllowWhileIdle", new GmsDirectHeartbeatHook());
        return count;
    }

    static boolean isFcmIntent(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        return ACTION_C2DM_RECEIVE.equals(action) || ACTION_FCM_EVENT.equals(action) || ACTION_C2DM_REG.equals(action);
    }

    static boolean isFcmPkgAllowed(String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        Set<String> allow = ConfigStore.getPkgList("fcm_allow_pkgs", null);
        return allow.isEmpty() || allow.contains(pkg);
    }

    /**
     * For aggressive rules (Force-Stop wake, Keep-Notif, Low-Battery Standby):
     * Use user's fcm_allow_pkgs when configured; otherwise protect SAFE_CHAT_DEFAULTS only (never bloatware).
     */
    static boolean isTargetedChatPkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        Set<String> allow = ConfigStore.getPkgList("fcm_allow_pkgs", null);
        if (!allow.isEmpty()) return allow.contains(pkg);
        return SAFE_CHAT_DEFAULTS.contains(pkg);
    }

    static Intent extractIntentFromBroadcast(Object bro) {
        if (bro == null) return null;
        if (bro instanceof Intent) return (Intent) bro;
        try {
            Object intent = XposedHelpers.getObjectField(bro, "intent");
            if (intent instanceof Intent) return (Intent) intent;
        } catch (Throwable ignored) {
        }
        return null;
    }

    static void schedulePostFcmStandby(String pkg) {
        if (pkg == null || !ConfigStore.isEnabled("fcm_low_battery_standby", false)) return;
        if (!isTargetedChatPkg(pkg)) return;
        Runnable prev = sStandbyTasks.remove(pkg);
        if (prev != null) sMainHandler.removeCallbacks(prev);
        Runnable task = new StandbyTrimRunnable(pkg);
        sStandbyTasks.put(pkg, task);
        sMainHandler.postDelayed(task, STANDBY_DELAY_MS);
    }

    private static final class StandbyTrimRunnable implements Runnable {
        private final String pkg;

        StandbyTrimRunnable(String pkg) {
            this.pkg = pkg;
        }

        @Override
        public void run() {
            sStandbyTasks.remove(pkg);
            if (!ConfigStore.isEnabled("fcm_low_battery_standby", false)) return;
            long token = Binder.clearCallingIdentity();
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object thread = at.getDeclaredMethod("currentActivityThread").invoke(null);
                if (thread == null) return;
                Object ctxObj = at.getDeclaredMethod("getSystemContext").invoke(thread);
                if (!(ctxObj instanceof Context)) return;
                Context ctx = (Context) ctxObj;
                ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
                if (am == null) return;
                List<ActivityManager.RunningAppProcessInfo> running = am.getRunningAppProcesses();
                if (running != null) {
                    for (int i = 0; i < running.size(); i++) {
                        ActivityManager.RunningAppProcessInfo p = running.get(i);
                        boolean match = pkg.equals(p.processName);
                        if (!match && p.pkgList != null) {
                            for (int j = 0; j < p.pkgList.length; j++) {
                                if (pkg.equals(p.pkgList[j])) {
                                    match = true;
                                    break;
                                }
                            }
                        }
                        if (match && p.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) {
                            return; // User opened app or active VoIP call
                        }
                    }
                }
                Object usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE);
                if (usm != null) {
                    try {
                        XposedHelpers.callMethod(usm, "setAppStandbyBucket", pkg, Integer.valueOf(40));
                    } catch (Throwable ignored) {
                    }
                }
                am.killBackgroundProcesses(pkg);
            } catch (Throwable ignored) {
            } finally {
                Binder.restoreCallingIdentity(token);
            }
        }
    }

    private static final class FcmBroadcastIntentHook extends XC_MethodHook {
        private final int intentIdx;

        FcmBroadcastIntentHook(int intentIdx) {
            this.intentIdx = intentIdx;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_fix", false)) return;
            if (param.args == null || param.args.length <= intentIdx) return;
            if (!(param.args[intentIdx] instanceof Intent)) return;
            Intent intent = (Intent) param.args[intentIdx];
            if (!isFcmIntent(intent)) return;
            String targetPkg = intent.getPackage();
            if (targetPkg == null && intent.getComponent() != null) {
                targetPkg = intent.getComponent().getPackageName();
            }
            if (isFcmPkgAllowed(targetPkg)) {
                intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                if (targetPkg != null) {
                    schedulePostFcmStandby(targetPkg);
                }
            }
        }
    }

    private static final class ForceStopWakeHook extends XC_MethodHook {
        private final int pkgIdx;
        private final int stoppedIdx;

        ForceStopWakeHook(int pkgIdx, int stoppedIdx) {
            this.pkgIdx = pkgIdx;
            this.stoppedIdx = stoppedIdx;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_fix", false) || !ConfigStore.isEnabled("fcm_force_stop_wake", false)) {
                return;
            }
            if (param.args == null || param.args.length <= stoppedIdx) return;
            if (!Boolean.TRUE.equals(param.args[stoppedIdx])) return;
            String pkg = param.args[pkgIdx] instanceof String ? (String) param.args[pkgIdx] : null;
            if (isTargetedChatPkg(pkg)) {
                param.setResult(null);
            }
        }
    }

    private static final class KeepNotifSwipeHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_keep_notif", false)) return;
            if (param.args == null || param.args.length < 8) return;
            String pkg = param.args[2] instanceof String ? (String) param.args[2] : null;
            int reason = param.args[7] instanceof Integer ? ((Integer) param.args[7]).intValue() : -1;
            if ((reason == 5 || reason == 10020 || reason == 10021) && isTargetedChatPkg(pkg)) {
                param.setResult(null);
            }
        }
    }

    private static final class FcmBroadcastFilterHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_fix", false)) return;
            if (param.args == null || param.args.length < 2) return;
            Intent intent = extractIntentFromBroadcast(param.args[0]);
            if (!isFcmIntent(intent)) return;
            String targetPkg = intent.getPackage();
            if (targetPkg == null && param.args[1] instanceof ResolveInfo) {
                ResolveInfo ri = (ResolveInfo) param.args[1];
                if (ri.activityInfo != null) targetPkg = ri.activityInfo.packageName;
            }
            if (isFcmPkgAllowed(targetPkg)) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class FcmKeepFrozenHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_fix", false)) return;
            if (param.args == null || param.args.length < 1) return;
            Intent intent = extractIntentFromBroadcast(param.args[0]);
            if (!isFcmIntent(intent)) return;
            if (isFcmPkgAllowed(intent.getPackage())) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class FcmBringupHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_fix", false)) return;
            if (param.args == null || param.args.length < 2) return;
            String callerPkg = param.args[0] instanceof String ? (String) param.args[0] : null;
            String targetPkg = null;
            if (param.args[1] instanceof ComponentInfo) {
                targetPkg = ((ComponentInfo) param.args[1]).packageName;
            }
            if (!isFcmPkgAllowed(targetPkg)) return;
            if (PKG_GMS.equals(callerPkg) || (targetPkg != null && targetPkg.equals(callerPkg))) {
                param.setResult(Boolean.FALSE);
            }
        }
    }

    private static final class StealthFreezeGuardHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("recents_stealth", false)) return;
            if (param.args == null || param.args.length < 2) return;
            String pkg = null;
            boolean isFreeze = false;
            if (param.args[0] instanceof String && param.args[1] instanceof Boolean) {
                pkg = (String) param.args[0];
                isFreeze = ((Boolean) param.args[1]).booleanValue();
            } else if (param.args.length >= 3 && param.args[1] instanceof String && param.args[2] instanceof Boolean) {
                pkg = (String) param.args[1];
                isFreeze = ((Boolean) param.args[2]).booleanValue();
            }
            if (!isFreeze || pkg == null) return;
            Set<String> protectedPkgs = ConfigStore.getPkgList("recents_stealth_pkgs", null);
            if (protectedPkgs.contains(pkg)) {
                param.setResult(null);
            }
        }
    }

    private static final class RecentsStealthRemoveTaskHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("recents_stealth", false)) return;
            if (param.args == null || param.args.length < 2) return;
            if (!Boolean.TRUE.equals(param.args[1])) return;
            Set<String> protectedPkgs = ConfigStore.getPkgList("recents_stealth_pkgs", null);
            if (protectedPkgs.isEmpty()) return;
            int taskId = ((Integer) param.args[0]).intValue();
            String pkg = resolvePackageForTask(param.thisObject, taskId);
            if (pkg != null && protectedPkgs.contains(pkg)) {
                param.args[1] = Boolean.FALSE;
            }
        }

        private String resolvePackageForTask(Object ams, int taskId) {
            try {
                Object atm = XposedHelpers.getObjectField(ams, "mActivityTaskManager");
                if (atm == null) return null;
                Object root = XposedHelpers.getObjectField(atm, "mRootWindowContainer");
                if (root == null) return null;
                Object task = XposedHelpers.callMethod(root, "anyTaskForId", Integer.valueOf(taskId));
                if (task == null) return null;
                Object baseIntent = XposedHelpers.getObjectField(task, "intent");
                if (baseIntent instanceof Intent) {
                    Intent in = (Intent) baseIntent;
                    if (in.getComponent() != null) return in.getComponent().getPackageName();
                    if (in.getPackage() != null) return in.getPackage();
                }
                Object realAct = XposedHelpers.getObjectField(task, "realActivity");
                if (realAct instanceof android.content.ComponentName) {
                    return ((android.content.ComponentName) realAct).getPackageName();
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    private static final class UpSlideReserveHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("recents_stealth", false)) return;
            if (param.args == null || param.args.length < 6) return;
            Set<String> protectedPkgs = ConfigStore.getPkgList("recents_stealth_pkgs", null);
            if (protectedPkgs.isEmpty()) return;
            Object listObj = param.args[5];
            List<String> reserve;
            if (listObj instanceof List) {
                @SuppressWarnings("unchecked")
                List<String> existing = (List<String>) listObj;
                reserve = new ArrayList<String>(existing);
            } else {
                reserve = new ArrayList<String>();
            }
            for (String p : protectedPkgs) {
                if (!reserve.contains(p)) reserve.add(p);
            }
            param.args[5] = reserve;
        }
    }

    /**
     * Clamps GMS GCM_HB_ALARM / GCM_CONN_ALARM inside system_server AlarmManagerService#setImpl.
     * Never injects into com.google.android.gms -> com.google.android.gms.unstable (Play Integrity) stays 100% pure!
     */
    private static final class SystemServerGmsHeartbeatHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_gms_heartbeat", false)) return;
            if (param.args == null || param.args.length < 12) return;
            String callingPkg = param.args[11] instanceof String ? (String) param.args[11] : null;
            if (!PKG_GMS.equals(callingPkg)) return;
            if (!(param.args[0] instanceof Integer) || !(param.args[1] instanceof Long)) return;

            String tag = param.args[6] instanceof String ? (String) param.args[6] : null;
            String action = null;
            if (param.args[4] instanceof PendingIntent) {
                try {
                    Object intentObj = XposedHelpers.callMethod(param.args[4], "getIntent");
                    if (intentObj instanceof Intent) {
                        action = ((Intent) intentObj).getAction();
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!isGmsHeartbeatTag(tag) && !isGmsHeartbeatTag(action)) {
                return;
            }
            int type = ((Integer) param.args[0]).intValue();
            long triggerAt = ((Long) param.args[1]).longValue();
            long now = (type == AlarmManager.ELAPSED_REALTIME || type == AlarmManager.ELAPSED_REALTIME_WAKEUP)
                    ? SystemClock.elapsedRealtime()
                    : System.currentTimeMillis();
            long delay = triggerAt - now;
            if (delay > MAX_HEARTBEAT_DELAY_MS) {
                param.args[1] = Long.valueOf(now + MAX_HEARTBEAT_DELAY_MS);
            }
        }

        private boolean isGmsHeartbeatTag(String s) {
            if (s == null || s.isEmpty()) return false;
            return s.contains("GCM_HB_ALARM") || s.contains("GCM_CONN_ALARM")
                    || s.contains("MCS_HEARTBEAT") || s.contains("HEARTBEAT");
        }
    }

    private static final class GmsDirectHeartbeatHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("fcm_gms_direct_hook", false)) return;
            if (param.args == null || param.args.length < 3) return;
            if (!(param.args[0] instanceof Integer) || !(param.args[1] instanceof Long) || !(param.args[2] instanceof PendingIntent)) {
                return;
            }
            int type = ((Integer) param.args[0]).intValue();
            long triggerAt = ((Long) param.args[1]).longValue();
            PendingIntent pi = (PendingIntent) param.args[2];
            try {
                Object intentObj = XposedHelpers.callMethod(pi, "getIntent");
                if (!(intentObj instanceof Intent)) return;
                String act = ((Intent) intentObj).getAction();
                if (act == null || (!act.contains("HEARTBEAT") && !act.contains("GCM_HB") && !act.contains("GCM_CONN") && !act.contains("MCS"))) {
                    return;
                }
                long now = (type == AlarmManager.ELAPSED_REALTIME || type == AlarmManager.ELAPSED_REALTIME_WAKEUP)
                        ? SystemClock.elapsedRealtime()
                        : System.currentTimeMillis();
                long delay = triggerAt - now;
                if (delay > MAX_HEARTBEAT_DELAY_MS) {
                    param.args[1] = Long.valueOf(now + MAX_HEARTBEAT_DELAY_MS);
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
