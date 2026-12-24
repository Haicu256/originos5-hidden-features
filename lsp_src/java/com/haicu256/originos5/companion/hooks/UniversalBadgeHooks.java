package com.haicu256.originos5.companion.hooks;

import android.app.Notification;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.service.notification.StatusBarNotification;
import com.haicu256.originos5.companion.ConfigStore;
import com.haicu256.originos5.companion.HookEntry;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Universal Accurate App Icon Badges for OriginOS 5 (system_server + SystemUI):
 * - system_server: hooks NotificationManagerService#notifyListenersPostedAndLogLocked &
 *   NotificationListeners#prepareNotifyPostedLocked/notifyRemovedLocked, computes live active count,
 *   enables the package in content://com.android.systemui.desktopiconprovider/desktopIcon, and
 *   broadcasts abe.action.CHANGE_APPLICATION_NOTIFICATION_NUM to com.bbk.launcher2.
 * - SystemUI: hooks com.vivo.systemui.statusbar.notification.NotificationOpsManager badge whitelist
 *   methods (isShowVivoBadgeEnable, isDesktopAppIconBadgeEnable, shouldOpenBadgeSwitch, etc.).
 */
public final class UniversalBadgeHooks {
    private static final String ACTION_CHANGE_NUM = "abe.action.CHANGE_APPLICATION_NOTIFICATION_NUM";
    private static final String PKG_LAUNCHER = "com.bbk.launcher2";
    private static final Uri OS5_DESKTOP_ICON_URI =
            Uri.parse("content://com.android.systemui.desktopiconprovider/desktopIcon");

    private static final Set<String> EXCLUDED_PKGS = new HashSet<String>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.vivo.systemuiplugin",
            "com.bbk.launcher2",
            "com.android.providers.downloads",
            "com.vivo.abe"
    ));

    private static final Set<String> SYSUI_BADGE_METHODS = new HashSet<String>(Arrays.asList(
            "isShowVivoBadgeEnable",
            "isDesktopAppIconBadgeEnable",
            "isDesktopAppIconBadgeEnableForLocal",
            "shouldOpenBadgeSwitch",
            "isSupportBadge",
            "isBadgeIconDefaultOn"
    ));

    private static volatile Object sNmsInstance;
    private static volatile Field sNmsNotifListField;
    private static volatile Field sNmsContextField;
    private static volatile Method sNmsGetContextMethod;
    private static volatile Method sRecGetSbnMethod;
    private static volatile Field sRecSbnField;

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<String, List<String>> sLaunchCache =
            new ConcurrentHashMap<String, List<String>>();
    private static final ConcurrentHashMap<String, Integer> sLastCount =
            new ConcurrentHashMap<String, Integer>();
    private static final Set<String> sSyncedDesktopKeys =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final ConcurrentHashMap<String, Runnable> sPendingUpdates =
            new ConcurrentHashMap<String, Runnable>();

    private UniversalBadgeHooks() {}

    public static int initSystem(ClassLoader cl) {
        int count = 0;
        count += SystemSecurityHooks.hookAll(
                cl, "com.android.server.notification.PreferencesHelper", "canShowBadge",
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (ConfigStore.isEnabled("universal_badge", false)) {
                            param.setResult(Boolean.TRUE);
                        }
                    }
                });

        try {
            Class<?> nmsCls = XposedHelpers.findClassIfExists(
                    "com.android.server.notification.NotificationManagerService", cl);
            if (nmsCls != null) {
                sNmsNotifListField = MultiAudioHooks.findField(nmsCls, "mNotificationList");
                sNmsContextField = MultiAudioHooks.findField(nmsCls, "mContext");
                try {
                    sNmsGetContextMethod = nmsCls.getMethod("getContext");
                } catch (Throwable ignored) {}

                Method[] methods = nmsCls.getDeclaredMethods();
                NmsPostedHook postedCb = new NmsPostedHook();
                for (int i = 0; i < methods.length; i++) {
                    if ("notifyListenersPostedAndLogLocked".equals(methods[i].getName())
                            && methods[i].getParameterTypes().length >= 1) {
                        XposedBridge.hookMethod(methods[i], postedCb);
                        count++;
                    }
                }
            }

            Class<?> listenersCls = XposedHelpers.findClassIfExists(
                    "com.android.server.notification.NotificationManagerService$NotificationListeners", cl);
            if (listenersCls != null) {
                Field outerF = null;
                Field[] fields = listenersCls.getDeclaredFields();
                for (int i = 0; i < fields.length; i++) {
                    if (fields[i].getName().startsWith("this$")) {
                        fields[i].setAccessible(true);
                        outerF = fields[i];
                        break;
                    }
                }
                ListenersHook lHook = new ListenersHook(outerF);
                Method[] methods = listenersCls.getDeclaredMethods();
                for (int i = 0; i < methods.length; i++) {
                    String n = methods[i].getName();
                    if (("prepareNotifyPostedLocked".equals(n)
                            || "notifyPostedLocked".equals(n)
                            || "notifyRemovedLocked".equals(n))
                            && methods[i].getParameterTypes().length >= 1) {
                        XposedBridge.hookMethod(methods[i], lHook);
                        count++;
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR UniversalBadge system: " + t);
        }
        return count;
    }

    public static int initSystemUi(ClassLoader cl) {
        int count = 0;
        try {
            Class<?> opsCls = XposedHelpers.findClassIfExists(
                    "com.vivo.systemui.statusbar.notification.NotificationOpsManager", cl);
            if (opsCls == null) return 0;
            final Field ctxField = MultiAudioHooks.findField(opsCls, "mContext");
            XC_MethodHook cb = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!ConfigStore.isEnabled("universal_badge", false)) return;
                    if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof String)) return;
                    String pkg = (String) param.args[0];
                    if (pkg.isEmpty() || EXCLUDED_PKGS.contains(pkg)) return;
                    Context ctx = null;
                    if (ctxField != null && param.thisObject != null) {
                        try {
                            Object o = ctxField.get(param.thisObject);
                            if (o instanceof Context) ctx = (Context) o;
                        } catch (Throwable ignored) {}
                    }
                    if (ctx == null || isUserApp(ctx, pkg)) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            };
            Method[] methods = opsCls.getDeclaredMethods();
            for (int i = 0; i < methods.length; i++) {
                Method m = methods[i];
                if (!SYSUI_BADGE_METHODS.contains(m.getName())) continue;
                if (m.getReturnType() != boolean.class) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length >= 1 && pt[0] == String.class) {
                    XposedBridge.hookMethod(m, cb);
                    count++;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(HookEntry.TAG + "ERR UniversalBadge sysui: " + t);
        }
        return count;
    }

    private static void scheduleBadgeSync(final String pkg, final int userId) {
        if (pkg == null || pkg.isEmpty() || EXCLUDED_PKGS.contains(pkg)) return;
        final String key = pkg + "|" + userId;
        Runnable prev = sPendingUpdates.remove(key);
        if (prev != null) sMainHandler.removeCallbacks(prev);
        Runnable task = new Runnable() {
            @Override
            public void run() {
                sPendingUpdates.remove(key);
                syncBadge(pkg, userId);
            }
        };
        sPendingUpdates.put(key, task);
        sMainHandler.postDelayed(task, 300L);
    }

    private static void syncBadge(String pkg, int userId) {
        if (!ConfigStore.isEnabled("universal_badge", false)) return;
        Object nms = sNmsInstance;
        if (nms == null) return;
        Context ctx = resolveNmsContext(nms);
        if (ctx == null) return;
        if (!isUserOrLaunchableApp(ctx, pkg)) return;

        List<String> classes = resolveLaunchClasses(ctx, pkg);
        if (classes.isEmpty()) return;

        int count = computeActiveCount(nms, pkg, userId);
        String key = pkg + "|" + userId;
        Integer prev = sLastCount.get(key);
        if (prev != null && prev.intValue() == count && count == 0) return;
        sLastCount.put(key, Integer.valueOf(count));

        long token = Binder.clearCallingIdentity();
        try {
            if (count > 0 && sSyncedDesktopKeys.add(key)) {
                enableOs5DesktopBadge(ctx, pkg, userId);
            }
            UserHandle userAll = null;
            Method sendAsUser = null;
            try {
                userAll = (UserHandle) UserHandle.class.getField("ALL").get(null);
                sendAsUser = Context.class.getMethod("sendBroadcastAsUser", Intent.class, UserHandle.class);
            } catch (Throwable ignored) {}

            for (int i = 0; i < classes.size(); i++) {
                Intent intent = new Intent(ACTION_CHANGE_NUM);
                intent.setPackage(PKG_LAUNCHER);
                intent.putExtra("package", pkg);
                intent.putExtra("class", classes.get(i));
                intent.putExtra("badgenumber", count);
                intent.putExtra("userId", userId);
                if (sendAsUser != null && userAll != null) {
                    sendAsUser.invoke(ctx, intent, userAll);
                } else {
                    ctx.sendBroadcast(intent);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static void enableOs5DesktopBadge(Context ctx, String pkg, int userId) {
        try {
            int uid = resolveUid(ctx, pkg, userId);
            if (uid <= 0) return;
            ContentValues cv = new ContentValues();
            cv.put("uid", Integer.valueOf(uid));
            cv.put("pkg", pkg);
            cv.put("isOn", "true");
            ctx.getContentResolver().insert(OS5_DESKTOP_ICON_URI, cv);
        } catch (Throwable ignored) {}
    }

    private static int resolveUid(Context ctx, String pkg, int userId) {
        try {
            Method m = ctx.getPackageManager().getClass().getMethod(
                    "getPackageUidAsUser", String.class, int.class);
            Object r = m.invoke(ctx.getPackageManager(), pkg, Integer.valueOf(userId));
            if (r instanceof Integer && ((Integer) r).intValue() > 0) {
                return ((Integer) r).intValue();
            }
        } catch (Throwable ignored) {}
        try {
            int base = ctx.getPackageManager().getApplicationInfo(pkg, 0).uid;
            return userId > 0 ? userId * 100000 + (base % 100000) : base;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static int computeActiveCount(Object nms, String pkg, int userId) {
        if (sNmsNotifListField == null) return 0;
        List<?> snapshot;
        try {
            Object listObj = sNmsNotifListField.get(nms);
            if (!(listObj instanceof List)) return 0;
            snapshot = new ArrayList<Object>((List<?>) listObj);
        } catch (Throwable ignored) {
            return 0;
        }
        int total = 0;
        int summaryFallback = 0;
        for (int i = 0; i < snapshot.size(); i++) {
            StatusBarNotification sbn = extractSbn(snapshot.get(i));
            if (sbn == null || !pkg.equals(sbn.getPackageName())) continue;
            if (extractUserId(sbn) != userId) continue;
            Notification n = sbn.getNotification();
            if (n == null) continue;
            if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) continue;
            if ((n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) continue;
            int num = n.number > 1 ? n.number : 1;
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) summaryFallback += num;
            else total += num;
        }
        int res = total > 0 ? total : summaryFallback;
        if (res < 0) res = 0;
        if (res > 999) res = 999;
        return res;
    }

    private static List<String> resolveLaunchClasses(Context ctx, String pkg) {
        List<String> cached = sLaunchCache.get(pkg);
        if (cached != null) return cached;
        Set<String> set = new LinkedHashSet<String>();
        try {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            q.setPackage(pkg);
            List<ResolveInfo> infos = ctx.getPackageManager().queryIntentActivities(q, 0);
            if (infos != null) {
                for (int i = 0; i < infos.size(); i++) {
                    ResolveInfo ri = infos.get(i);
                    if (ri.activityInfo != null && ri.activityInfo.name != null && !ri.activityInfo.name.isEmpty()) {
                        set.add(ri.activityInfo.name);
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            Intent li = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (li != null && li.getComponent() != null) {
                String cn = li.getComponent().getClassName();
                if (cn != null && !cn.isEmpty()) set.add(cn);
            }
        } catch (Throwable ignored) {}
        List<String> list = new ArrayList<String>(set);
        sLaunchCache.put(pkg, list);
        return list;
    }

    private static boolean isUserApp(Context ctx, String pkg) {
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                    || (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isUserOrLaunchableApp(Context ctx, String pkg) {
        return isUserApp(ctx, pkg) || !resolveLaunchClasses(ctx, pkg).isEmpty();
    }

    private static Context resolveNmsContext(Object nms) {
        try {
            if (sNmsGetContextMethod != null) {
                Object c = sNmsGetContextMethod.invoke(nms);
                if (c instanceof Context) return (Context) c;
            }
            if (sNmsContextField != null) {
                Object c = sNmsContextField.get(nms);
                if (c instanceof Context) return (Context) c;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static StatusBarNotification extractSbn(Object rec) {
        if (rec == null) return null;
        if (rec instanceof StatusBarNotification) return (StatusBarNotification) rec;
        try {
            if (sRecGetSbnMethod == null) {
                try {
                    sRecGetSbnMethod = rec.getClass().getMethod("getSbn");
                } catch (Throwable ignored) {}
            }
            if (sRecGetSbnMethod != null) {
                Object r = sRecGetSbnMethod.invoke(rec);
                if (r instanceof StatusBarNotification) return (StatusBarNotification) r;
            }
            if (sRecSbnField == null) {
                sRecSbnField = MultiAudioHooks.findField(rec.getClass(), "sbn");
            }
            if (sRecSbnField != null) {
                Object r = sRecSbnField.get(rec);
                if (r instanceof StatusBarNotification) return (StatusBarNotification) r;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static int extractUserId(StatusBarNotification sbn) {
        try {
            Object u = sbn.getUser();
            if (u != null) {
                Object id = UserHandle.class.getMethod("getIdentifier").invoke(u);
                if (id instanceof Integer) return ((Integer) id).intValue();
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static final class NmsPostedHook extends XC_MethodHook {
        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (sNmsInstance == null && param.thisObject != null) {
                sNmsInstance = param.thisObject;
            }
            if (!ConfigStore.isEnabled("universal_badge", false)) return;
            if (param.args == null || param.args.length < 1) return;
            StatusBarNotification sbn = extractSbn(param.args[0]);
            if (sbn != null) {
                scheduleBadgeSync(sbn.getPackageName(), extractUserId(sbn));
            }
        }
    }

    private static final class ListenersHook extends XC_MethodHook {
        private final Field outerField;

        ListenersHook(Field outerField) {
            this.outerField = outerField;
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            if (!ConfigStore.isEnabled("universal_badge", false)) return;
            if (sNmsInstance == null && outerField != null && param.thisObject != null) {
                try {
                    sNmsInstance = outerField.get(param.thisObject);
                } catch (Throwable ignored) {}
            }
            if (param.args == null || param.args.length < 1) return;
            StatusBarNotification sbn = extractSbn(param.args[0]);
            if (sbn != null) {
                scheduleBadgeSync(sbn.getPackageName(), extractUserId(sbn));
            }
        }
    }
}
